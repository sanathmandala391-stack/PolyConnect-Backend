package com.polyconnect.service;

import com.polyconnect.dto.CertificateDtos.CertificateApplicationRequest;
import com.polyconnect.dto.CertificateDtos.CertificateApplicationResponse;
import com.polyconnect.dto.CertificateDtos.HodCertificateActionRequest;
import com.polyconnect.entity.*;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.CertificateApplicationRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Handles student certificate / bonafide applications, automatic department HOD routing,
 * real-time notifications, and asynchronous email alerts to both HODs and students.
 */
@Service
public class CertificateApplicationService {

    private static final Logger log = LoggerFactory.getLogger(CertificateApplicationService.class);
    private static final DateTimeFormatter APP_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final CertificateApplicationRepository certificateRepo;
    private final StudentRepository studentRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final EmailService emailService;
    private final Executor mailExecutor;

    @Autowired
    public CertificateApplicationService(
        CertificateApplicationRepository certificateRepo,
        StudentRepository studentRepository,
        UserRepository userRepository,
        NotificationService notificationService,
        EmailService emailService
    ) {
        this(
            certificateRepo,
            studentRepository,
            userRepository,
            notificationService,
            emailService,
            Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "cert-mail-worker");
                t.setDaemon(true);
                return t;
            })
        );
    }

    // Deterministic constructor for unit tests
    CertificateApplicationService(
        CertificateApplicationRepository certificateRepo,
        StudentRepository studentRepository,
        UserRepository userRepository,
        NotificationService notificationService,
        EmailService emailService,
        Executor mailExecutor
    ) {
        this.certificateRepo = certificateRepo;
        this.studentRepository = studentRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.emailService = emailService;
        this.mailExecutor = mailExecutor;
    }

    /**
     * Submits a student's certificate application, routes it to their college department HOD,
     * creates a portal notification for the HOD, and sends an email notification.
     */
    @Transactional
    public CertificateApplicationResponse submitApplication(CertificateApplicationRequest req) {
        Long studentId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(studentId)
            .orElseThrow(() -> new ResourceNotFoundException("Student record not found for ID " + studentId));

        if (student.getCollege() == null || student.getBranch() == null) {
            throw new TenantAccessDeniedException("Your student profile must belong to a college and branch before applying.");
        }

        List<User> deptHods = findDepartmentHods(student.getCollege().getId(), student.getBranch().getId());
        User primaryHod = deptHods.isEmpty() ? null : deptHods.get(0);

        LocalDateTime now = LocalDateTime.now();
        CertificateApplication app = new CertificateApplication();
        app.setApplicationNumber(generateApplicationNumber());
        app.setStudent(student);
        app.setCollege(student.getCollege());
        app.setBranch(student.getBranch());
        app.setCertificateType(req.certificateType().trim().toUpperCase());
        app.setPurpose(req.purpose().trim());
        app.setAcademicYear(req.academicYear() != null && !req.academicYear().isBlank()
            ? req.academicYear().trim()
            : defaultAcademicYear());
        app.setSemester(req.semester() != null && !req.semester().isBlank()
            ? req.semester().trim()
            : student.getCurrentSemester());
        app.setAdditionalRemarks(req.additionalRemarks() != null ? req.additionalRemarks().trim() : null);
        app.setStatus(CertificateStatus.SUBMITTED);
        app.setSubmittedAt(now);
        app.setForwardedToHodAt(now);

        if (primaryHod != null) {
            app.setAssignedHod(primaryHod);
            app.setAssignedHodName(primaryHod.getFullName());
            if (emailService.isEmailConfigured() && primaryHod.getEmail() != null && !primaryHod.getEmail().isBlank()) {
                app.setHodNotifiedEmail(primaryHod.getEmail());
            }
        }

        CertificateApplication saved = certificateRepo.save(app);

        for (User hod : deptHods) {
            try {
                notificationService.sendNotification(
                    hod,
                    "New Certificate Request: " + CertificateApplicationResponse.formatCertificateLabel(saved.getCertificateType()),
                    student.getFullName() + " (" + student.getPin() + ") applied for "
                        + CertificateApplicationResponse.formatCertificateLabel(saved.getCertificateType())
                        + " — Purpose: " + saved.getPurpose(),
                    "CERTIFICATE_REQUEST",
                    "/hod/certificates"
                );
            } catch (Exception e) {
                log.warn("Could not save in-app notification for HOD {}: {}", hod.getId(), e.getMessage());
            }

            if (hod.getEmail() != null && !hod.getEmail().isBlank()) {
                sendHodSubmissionEmailAsync(hod, saved);
            }
        }

        return CertificateApplicationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<CertificateApplicationResponse> getMyApplications() {
        Long studentId = TenantContext.getCurrentUser().getId();
        return certificateRepo.findByStudentIdWithDetails(studentId)
            .stream()
            .map(CertificateApplicationResponse::from)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<CertificateApplicationResponse> getDepartmentApplications(CertificateStatus statusFilter) {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();

        List<CertificateApplication> list = (statusFilter != null)
            ? certificateRepo.findByDepartmentAndStatusWithDetails(collegeId, branchId, statusFilter)
            : certificateRepo.findByDepartmentWithDetails(collegeId, branchId);

        return list.stream()
            .map(CertificateApplicationResponse::from)
            .toList();
    }

    /**
     * Advances a certificate request through HOD review stages and notifies/emails the student
     * automatically upon completion (READY_FOR_COLLECTION), approval, or rejection.
     */
    @Transactional
    public CertificateApplicationResponse updateApplicationStatus(Long applicationId, HodCertificateActionRequest req) {
        if (req == null || req.status() == null) {
            throw new IllegalArgumentException("Target certificate status is required.");
        }

        CertificateApplication app = certificateRepo.findById(applicationId)
            .orElseThrow(() -> new ResourceNotFoundException("Certificate application #" + applicationId + " not found."));

        TenantContext.validateHodScope(app.getCollege().getId(), app.getBranch().getId());

        User currentHod = TenantContext.getCurrentUser() != null
            ? userRepository.findById(TenantContext.getCurrentUser().getId()).orElse(null)
            : null;

        LocalDateTime now = LocalDateTime.now();
        CertificateStatus nextStatus = req.status();
        app.setStatus(nextStatus);
        app.setDecidedBy(currentHod);
        if (currentHod != null && app.getAssignedHodName() == null) {
            app.setAssignedHod(currentHod);
            app.setAssignedHodName(currentHod.getFullName());
        }

        if (req.hodRemarks() != null && !req.hodRemarks().isBlank()) {
            app.setHodRemarks(req.hodRemarks().trim());
        }

        String defaultLocation = String.format(
            "%s HOD Office / Academic Section, %s",
            app.getBranch() != null ? app.getBranch().getName() : "Department",
            app.getCollege() != null ? app.getCollege().getName() : "College"
        );
        if (req.collectionLocation() != null && !req.collectionLocation().isBlank()) {
            app.setCollectionLocation(req.collectionLocation().trim());
        } else if ((nextStatus == CertificateStatus.READY_FOR_COLLECTION || nextStatus == CertificateStatus.COLLECTED)
                && (app.getCollectionLocation() == null || app.getCollectionLocation().isBlank())) {
            app.setCollectionLocation(defaultLocation);
        }

        switch (nextStatus) {
            case UNDER_REVIEW -> {
                if (app.getReviewedAt() == null) app.setReviewedAt(now);
            }
            case APPROVED -> {
                if (app.getReviewedAt() == null) app.setReviewedAt(now);
                if (app.getApprovedAt() == null) app.setApprovedAt(now);
            }
            case READY_FOR_COLLECTION -> {
                if (app.getReviewedAt() == null) app.setReviewedAt(now);
                if (app.getApprovedAt() == null) app.setApprovedAt(now);
                if (app.getReadyAt() == null) app.setReadyAt(now);
            }
            case COLLECTED -> {
                if (app.getReviewedAt() == null) app.setReviewedAt(now);
                if (app.getApprovedAt() == null) app.setApprovedAt(now);
                if (app.getReadyAt() == null) app.setReadyAt(now);
                if (app.getCollectedAt() == null) app.setCollectedAt(now);
            }
            case REJECTED -> {
                if (app.getReviewedAt() == null) app.setReviewedAt(now);
                app.setRejectedAt(now);
            }
            default -> {}
        }

        CertificateApplication saved = certificateRepo.save(app);
        notifyStudentOnStatusChange(saved);
        return CertificateApplicationResponse.from(saved);
    }

    private List<User> findDepartmentHods(Long collegeId, Long branchId) {
        List<User> allHods = userRepository.findByCollegeIdAndBranchIdAndRole(collegeId, branchId, Role.HOD);
        List<User> approved = allHods.stream()
            .filter(u -> u.getStatus() == UserStatus.APPROVED)
            .sorted(Comparator.comparing(User::getId))
            .toList();
        return approved.isEmpty()
            ? allHods.stream().sorted(Comparator.comparing(User::getId)).toList()
            : approved;
    }

    private void notifyStudentOnStatusChange(CertificateApplication app) {
        Student student = app.getStudent();
        if (student == null) return;

        String certLabel = CertificateApplicationResponse.formatCertificateLabel(app.getCertificateType());
        CertificateStatus st = app.getStatus();

        if (st == CertificateStatus.READY_FOR_COLLECTION) {
            String loc = app.getCollectionLocation() != null ? app.getCollectionLocation() : "your Department HOD Office";
            String msg = "Please collect your " + certLabel + " from your " + loc
                + " (Ref: " + app.getApplicationNumber() + "). Carry your College ID card.";
            safeNotifyStudent(student, "Certificate Ready for Collection (" + app.getApplicationNumber() + ")", msg);
            sendStudentReadyEmailAsync(student, app, certLabel, loc);
        } else if (st == CertificateStatus.APPROVED) {
            String msg = "Your " + certLabel + " request (" + app.getApplicationNumber()
                + ") has been APPROVED by your HOD and is under preparation.";
            safeNotifyStudent(student, "Certificate Approved by HOD", msg);
            sendStudentStatusEmailAsync(student, app, certLabel,
                "[PolyConnect SBTET] Certificate Approved - " + app.getApplicationNumber(),
                "Your application (" + app.getApplicationNumber() + ") for " + certLabel
                    + " has been APPROVED by your Department HOD ("
                    + (app.getAssignedHodName() != null ? app.getAssignedHodName() : "HOD")
                    + ") and is currently under preparation. You will receive another email once it is ready for collection.");
        } else if (st == CertificateStatus.REJECTED) {
            String reason = app.getHodRemarks() != null && !app.getHodRemarks().isBlank()
                ? app.getHodRemarks()
                : "Please contact your Department HOD for clarification.";
            String msg = "Your " + certLabel + " request (" + app.getApplicationNumber()
                + ") was not approved. Remarks: " + reason;
            safeNotifyStudent(student, "Certificate Application Update", msg);
            sendStudentStatusEmailAsync(student, app, certLabel,
                "[PolyConnect SBTET] Certificate Application Returned - " + app.getApplicationNumber(),
                "Your application (" + app.getApplicationNumber() + ") for " + certLabel
                    + " was marked as REJECTED by the HOD.\nRemarks: " + reason);
        } else if (st == CertificateStatus.UNDER_REVIEW) {
            safeNotifyStudent(student, "Certificate Under HOD Review",
                "Your " + certLabel + " request (" + app.getApplicationNumber() + ") is currently under review by your Department HOD.");
        }
    }

    private void safeNotifyStudent(Student student, String title, String message) {
        try {
            notificationService.sendNotification(student, title, message, "CERTIFICATE_STATUS", "/student/certificates");
        } catch (Exception e) {
            log.warn("Could not save portal notification for student {}: {}", student.getId(), e.getMessage());
        }
    }

    private void sendHodSubmissionEmailAsync(User hod, CertificateApplication app) {
        String certLabel = CertificateApplicationResponse.formatCertificateLabel(app.getCertificateType());
        String subject = "[PolyConnect SBTET] New " + certLabel + " Request - " + app.getStudent().getPin();
        String body = "Dear " + hod.getFullName() + " (HOD - " + app.getBranch().getName() + "),\n\n"
            + "A student from your department has submitted an online Certificate / Bonafide Application.\n\n"
            + "--------------------------------------------------\n"
            + "Application No : " + app.getApplicationNumber() + "\n"
            + "Student Name   : " + app.getStudent().getFullName() + "\n"
            + "Student PIN    : " + app.getStudent().getPin() + "\n"
            + "College        : " + app.getCollege().getName() + " (" + app.getCollege().getCode() + ")\n"
            + "Department     : " + app.getBranch().getName() + " (" + app.getBranch().getCode() + ")\n"
            + "Semester       : " + (app.getSemester() != null ? app.getSemester() : "-") + "\n"
            + "Academic Year  : " + (app.getAcademicYear() != null ? app.getAcademicYear() : "-") + "\n"
            + "Certificate    : " + certLabel + "\n"
            + "Purpose        : " + app.getPurpose() + "\n"
            + (app.getAdditionalRemarks() != null && !app.getAdditionalRemarks().isBlank()
                ? "Student Note   : " + app.getAdditionalRemarks() + "\n"
                : "")
            + "--------------------------------------------------\n\n"
            + "Please log in to your PolyConnect HOD Dashboard -> Certificate Requests (/hod/certificates) "
            + "to review, approve, and mark it Ready for Collection.\n\n"
            + "Regards,\n"
            + "PolyConnect SBTET Academic Portal";

        dispatchEmailAsync(hod.getEmail(), subject, body);
    }

    private void sendStudentReadyEmailAsync(Student student, CertificateApplication app, String certLabel, String location) {
        if (student.getEmail() == null || student.getEmail().isBlank()) return;
        String subject = "[PolyConnect SBTET] Certificate Ready for Collection - " + app.getApplicationNumber();
        String body = "Dear " + student.getFullName() + " (" + student.getPin() + "),\n\n"
            + "Good news! Your " + certLabel + " has been APPROVED & COMPLETED.\n\n"
            + "Please collect your certificate from:\n"
            + "  " + location + "\n\n"
            + "--------------------------------------------------\n"
            + "Application No : " + app.getApplicationNumber() + "\n"
            + "Certificate    : " + certLabel + "\n"
            + "College        : " + app.getCollege().getName() + "\n"
            + "Department     : " + app.getBranch().getName() + "\n"
            + (app.getHodRemarks() != null && !app.getHodRemarks().isBlank()
                ? "HOD Remarks    : " + app.getHodRemarks() + "\n"
                : "")
            + "Office Hours   : 10:30 AM to 5:00 PM (All Working Days)\n"
            + "--------------------------------------------------\n\n"
            + "Please bring your College ID card and quote your Application Number (" + app.getApplicationNumber() + ") while collecting.\n\n"
            + "Regards,\n"
            + "Department of " + app.getBranch().getName() + "\n"
            + app.getCollege().getName();

        dispatchEmailAsync(student.getEmail(), subject, body);
    }

    private void sendStudentStatusEmailAsync(Student student, CertificateApplication app, String certLabel, String subject, String messageBody) {
        if (student.getEmail() == null || student.getEmail().isBlank()) return;
        String body = "Dear " + student.getFullName() + " (" + student.getPin() + "),\n\n"
            + messageBody + "\n\n"
            + "You can track live stage status anytime on PolyConnect -> Student Services -> Bonafide & Certificate Application.\n\n"
            + "Regards,\n"
            + "Department of " + app.getBranch().getName() + "\n"
            + app.getCollege().getName();
        dispatchEmailAsync(student.getEmail(), subject, body);
    }

    private void dispatchEmailAsync(String to, String subject, String body) {
        mailExecutor.execute(() -> {
            try {
                emailService.sendEmail(to, subject, body);
            } catch (Exception e) {
                log.error("Async certificate email failed for {}: {}", to, e.getMessage());
            }
        });
    }

    private String generateApplicationNumber() {
        String datePart = LocalDate.now().format(APP_DATE_FMT);
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        return "CERT-" + datePart + "-" + suffix;
    }

    private String defaultAcademicYear() {
        int year = LocalDate.now().getYear();
        int month = LocalDate.now().getMonthValue();
        int startYear = (month >= 6) ? year : year - 1;
        return startYear + "-" + (startYear + 1);
    }
}
