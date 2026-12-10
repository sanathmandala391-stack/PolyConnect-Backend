package com.polyconnect.controller;

import com.polyconnect.dto.CertificateDtos.CertificateApplicationResponse;
import com.polyconnect.dto.CertificateDtos.HodCertificateActionRequest;
import com.polyconnect.dto.OneAlertDtos.OneAlertRequest;
import com.polyconnect.dto.OneAlertDtos.TargetCriteria;
import com.polyconnect.entity.*;
import com.polyconnect.repository.AnnouncementRepository;
import com.polyconnect.repository.HodRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/hod")
@PreAuthorize("hasRole('HOD')")
public class HodController {

    private final DashboardService dashboardService;
    private final StudentApprovalService studentApprovalService;
    private final AttendanceService attendanceService;
    private final StudentRepository studentRepository;
    private final CertificateApplicationService certificateApplicationService;
    private final AnnouncementRepository announcementRepository;
    private final AnnouncementService announcementService;
    private final HodRepository hodRepository;
    private final OneAlertService oneAlertService;

    @org.springframework.beans.factory.annotation.Autowired
    public HodController(
        DashboardService dashboardService,
        StudentApprovalService studentApprovalService,
        AttendanceService attendanceService,
        StudentRepository studentRepository,
        CertificateApplicationService certificateApplicationService,
        AnnouncementRepository announcementRepository,
        AnnouncementService announcementService,
        HodRepository hodRepository,
        OneAlertService oneAlertService
    ) {
        this.dashboardService = dashboardService;
        this.studentApprovalService = studentApprovalService;
        this.attendanceService = attendanceService;
        this.studentRepository = studentRepository;
        this.certificateApplicationService = certificateApplicationService;
        this.announcementRepository = announcementRepository;
        this.announcementService = announcementService;
        this.hodRepository = hodRepository;
        this.oneAlertService = oneAlertService;
    }

    public HodController(
        DashboardService dashboardService,
        StudentApprovalService studentApprovalService,
        AttendanceService attendanceService,
        StudentRepository studentRepository,
        CertificateApplicationService certificateApplicationService
    ) {
        this(dashboardService, studentApprovalService, attendanceService, studentRepository,
                certificateApplicationService, null, null, null, null);
    }

    @GetMapping("/dashboard")
    public ResponseEntity<Map<String, Object>> getHodDashboard() {
        return ResponseEntity.ok(dashboardService.getHodDashboard());
    }

    @GetMapping("/approvals/pending")
    public ResponseEntity<List<StudentApproval>> getPendingStudentApprovals() {
        return ResponseEntity.ok(studentApprovalService.getPendingStudentApprovalsForCurrentHod());
    }

    @PostMapping("/approvals/{id}/decision")
    public ResponseEntity<StudentApproval> decideStudentApproval(
        @PathVariable Long id,
        @RequestParam boolean approve,
        @RequestParam(required = false, defaultValue = "") String reason
    ) {
        return ResponseEntity.ok(studentApprovalService.decideStudentApproval(id, approve, reason));
    }

    @GetMapping("/attendance")
    public ResponseEntity<List<Attendance>> getDepartmentAttendance() {
        return ResponseEntity.ok(attendanceService.getDepartmentAttendanceForCurrentHod());
    }

    @GetMapping("/attendance/detention-risks")
    public ResponseEntity<List<Attendance>> getDepartmentDetentionRisks() {
        return ResponseEntity.ok(attendanceService.getDepartmentDetentionRisksForCurrentHod());
    }

    @GetMapping("/students")
    public ResponseEntity<List<Student>> getDepartmentStudents() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();
        return ResponseEntity.ok(studentRepository.findByCollegeIdAndBranchId(collegeId, branchId));
    }

    @GetMapping("/certificates")
    public ResponseEntity<List<CertificateApplicationResponse>> getDepartmentCertificates(
        @RequestParam(required = false) CertificateStatus status
    ) {
        return ResponseEntity.ok(certificateApplicationService.getDepartmentApplications(status));
    }

    @PostMapping("/certificates/{id}/status")
    public ResponseEntity<CertificateApplicationResponse> updateCertificateStatus(
        @PathVariable Long id,
        @Valid @RequestBody HodCertificateActionRequest request
    ) {
        return ResponseEntity.ok(certificateApplicationService.updateApplicationStatus(id, request));
    }

    public record BranchNoticeRequest(String title, String content, String priority, Boolean sendEmail) {}

    @GetMapping("/notices")
    public ResponseEntity<List<Announcement>> getDepartmentNotices() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();
        return ResponseEntity.ok(
            announcementRepository.findByCollegeIdAndBranchIdAndTargetScopeOrderByPublishedAtDesc(
                collegeId, branchId, "BRANCH"
            )
        );
    }

    @PostMapping("/notices")
    public ResponseEntity<?> publishBranchNotice(@RequestBody BranchNoticeRequest req) {
        if (req == null || req.title() == null || req.title().isBlank()
                || req.content() == null || req.content().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Notice title and content are required."));
        }
        Long hodId = TenantContext.getCurrentUser().getId();
        Hod hod = hodRepository.findById(hodId).orElseThrow();

        Announcement input = new Announcement();
        input.setTitle(req.title().trim());
        input.setContent(req.content().trim());
        String prio = req.priority() != null ? req.priority().trim().toUpperCase() : "NORMAL";
        if (!Set.of("NORMAL", "URGENT", "CRITICAL").contains(prio)) prio = "NORMAL";
        input.setPriority(prio);
        input.setTargetScope("BRANCH");
        input.setCollege(hod.getCollege());
        input.setBranch(hod.getBranch());

        Announcement saved = announcementService.createAnnouncement(input, hod);

        if (oneAlertService != null && hod.getCollege() != null && hod.getBranch() != null) {
            try {
                NotificationPriority np = "CRITICAL".equals(prio)
                        ? NotificationPriority.CRITICAL
                        : ("URGENT".equals(prio) ? NotificationPriority.HIGH : NotificationPriority.NORMAL);
                oneAlertService.dispatchTargeted(
                        new TargetCriteria(hod.getCollege().getCode(), hod.getBranch().getCode(), null, null, "STUDENT"),
                        new OneAlertRequest(
                                "[" + hod.getBranch().getCode() + " HOD Notice] " + saved.getTitle(),
                                saved.getContent(),
                                OneAlertCategory.COLLEGE,
                                np,
                                InformationVerificationStatus.PUBLISHED,
                                "/student/dashboard",
                                null,
                                "HOD_BRANCH_NOTICE",
                                saved.getId(),
                                "HOD_NOTICE_" + saved.getId(),
                                !Boolean.FALSE.equals(req.sendEmail()),
                                null
                        )
                );
            } catch (Exception ignored) {}
        }
        return ResponseEntity.ok(saved);
    }
}
