package com.polyconnect.service;

import com.polyconnect.dto.OneAlertDtos.OneAlertRequest;
import com.polyconnect.entity.*;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.HodRepository;
import com.polyconnect.repository.StudentComplaintRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Student Support & Grievance Complaint Service.
 * Routes student complaints to the exact HOD of their college + branch, sends an immediate
 * Gmail SMTP email + OneAlert notification, and supports HOD tracking & resolution responses.
 */
@Service
public class ComplaintService {

    private static final Logger log = LoggerFactory.getLogger(ComplaintService.class);
    private static final Set<String> VALID_CATEGORIES = Set.of(
            "ATTENDANCE", "RESULT", "HALL_TICKET", "TIMETABLE", "COLLEGE_ISSUE", "TECHNICAL", "OTHER"
    );
    private static final Set<String> VALID_STATUSES = Set.of(
            "SUBMITTED", "UNDER_REVIEW", "ACTION_REQUIRED", "RESOLVED", "REJECTED"
    );

    private final StudentComplaintRepository complaintRepository;
    private final StudentRepository studentRepository;
    private final HodRepository hodRepository;
    private final EmailOutboxService emailOutboxService;
    private final OneAlertService oneAlertService;

    public ComplaintService(
            StudentComplaintRepository complaintRepository,
            StudentRepository studentRepository,
            HodRepository hodRepository,
            EmailOutboxService emailOutboxService,
            OneAlertService oneAlertService
    ) {
        this.complaintRepository = complaintRepository;
        this.studentRepository = studentRepository;
        this.hodRepository = hodRepository;
        this.emailOutboxService = emailOutboxService;
        this.oneAlertService = oneAlertService;
    }

    public record CreateComplaintRequest(String category, String subject, String description) {}

    public record HodRespondRequest(String status, String hodResponse) {}

    public record ComplaintViewDto(
            Long id,
            String ticketNumber,
            Long studentId,
            String studentName,
            String studentPin,
            String studentEmail,
            String branchCode,
            String collegeName,
            String category,
            String subject,
            String description,
            String status,
            String hodResponse,
            boolean hodEmailNotified,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            LocalDateTime resolvedAt
    ) {}

    @Transactional(readOnly = true)
    public List<ComplaintViewDto> getMyComplaints(Long studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));
        return complaintRepository.findByStudentIdOrderByCreatedAtDesc(studentId)
                .stream()
                .map(c -> toDto(c, student))
                .toList();
    }

    @Transactional
    public ComplaintViewDto submitComplaint(Long studentId, CreateComplaintRequest req) {
        if (req == null || req.subject() == null || req.subject().isBlank()
                || req.description() == null || req.description().isBlank()) {
            throw new IllegalArgumentException("Complaint subject and description are required.");
        }

        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));

        Long collegeId = student.getCollege() != null ? student.getCollege().getId() : null;
        Long branchId = student.getBranch() != null ? student.getBranch().getId() : null;

        Hod targetHod = null;
        if (collegeId != null && branchId != null) {
            targetHod = hodRepository.findFirstByCollegeIdAndBranchIdAndStatusIn(
                    collegeId, branchId, List.of(UserStatus.APPROVED)
            ).orElseGet(() -> hodRepository.findByCollegeIdAndBranchId(collegeId, branchId).orElse(null));
        }

        String category = req.category() != null ? req.category().trim().toUpperCase(Locale.ROOT) : "OTHER";
        if (!VALID_CATEGORIES.contains(category)) {
            category = "OTHER";
        }

        StudentComplaint complaint = new StudentComplaint();
        complaint.setTicketNumber(generateTicketNumber());
        complaint.setStudentId(student.getId());
        complaint.setCollegeId(collegeId);
        complaint.setBranchId(branchId);
        complaint.setAssignedHodId(targetHod != null ? targetHod.getId() : null);
        complaint.setCategory(category);
        complaint.setSubject(truncate(req.subject().trim(), 200));
        complaint.setDescription(req.description().trim());
        complaint.setStatus("SUBMITTED");

        StudentComplaint saved = complaintRepository.save(complaint);

        if (targetHod != null) {
            boolean emailQueued = notifyHodOfComplaint(saved, student, targetHod);
            saved.setHodEmailNotified(emailQueued);
            saved = complaintRepository.save(saved);
        }

        return toDto(saved, student);
    }

    @Transactional(readOnly = true)
    public List<ComplaintViewDto> getDepartmentComplaintsForCurrentHod() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();

        List<StudentComplaint> rows = complaintRepository.findByCollegeIdAndBranchIdOrderByCreatedAtDesc(collegeId, branchId);
        Map<Long, Student> studentCache = new HashMap<>();
        return rows.stream().map(c -> {
            Student st = studentCache.computeIfAbsent(c.getStudentId(), id -> studentRepository.findById(id).orElse(null));
            return toDto(c, st);
        }).toList();
    }

    @Transactional
    public ComplaintViewDto respondToComplaint(Long complaintId, HodRespondRequest req) {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();

        StudentComplaint complaint = complaintRepository.findByIdAndCollegeIdAndBranchId(complaintId, collegeId, branchId)
                .orElseThrow(() -> new TenantAccessDeniedException("Complaint #" + complaintId + " not found in your department."));

        String nextStatus = req.status() != null ? req.status().trim().toUpperCase(Locale.ROOT) : "UNDER_REVIEW";
        if (!VALID_STATUSES.contains(nextStatus)) {
            throw new IllegalArgumentException("Invalid complaint status: " + nextStatus);
        }

        complaint.setStatus(nextStatus);
        if (req.hodResponse() != null && !req.hodResponse().isBlank()) {
            complaint.setHodResponse(req.hodResponse().trim());
        }
        if ("RESOLVED".equals(nextStatus) || "REJECTED".equals(nextStatus)) {
            complaint.setResolvedAt(LocalDateTime.now(ZoneOffset.UTC));
        }

        StudentComplaint saved = complaintRepository.save(complaint);
        Student student = studentRepository.findById(saved.getStudentId()).orElse(null);

        if (student != null) {
            try {
                oneAlertService.dispatchToUser(
                        student,
                        new OneAlertRequest(
                                "Complaint Update [" + saved.getTicketNumber() + "]: " + nextStatus.replace('_', ' '),
                                "Your HOD updated complaint \"" + saved.getSubject() + "\" to status " + nextStatus
                                        + (saved.getHodResponse() != null ? ". HOD Remarks: " + saved.getHodResponse() : "."),
                                OneAlertCategory.COLLEGE,
                                "RESOLVED".equals(nextStatus) ? NotificationPriority.NORMAL : NotificationPriority.HIGH,
                                InformationVerificationStatus.VERIFIED,
                                "/student/support",
                                null,
                                "COMPLAINT_TICKET",
                                saved.getId(),
                                null,
                                true,
                                null
                        )
                );
            } catch (Exception ex) {
                log.warn("Could not notify student for complaint {}: {}", saved.getTicketNumber(), ex.getMessage());
            }
        }

        return toDto(saved, student);
    }

    private boolean notifyHodOfComplaint(StudentComplaint complaint, Student student, Hod hod) {
        boolean queued = false;
        try {
            if (hod.getEmail() != null && !hod.getEmail().isBlank()) {
                String branchCode = student.getBranch() != null ? student.getBranch().getCode() : "DEPT";
                String collegeName = student.getCollege() != null ? student.getCollege().getName() : "Polytechnic";
                String subject = String.format(
                        "[POLYCONNECT Grievance %s] %s (%s) — %s",
                        complaint.getTicketNumber(), student.getFullName(), student.getPin(), complaint.getCategory()
                );
                String text = String.format(
                        "Respected %s,\n\nA student from your department (%s - %s) has submitted a formal complaint/support ticket.\n\n"
                                + "Ticket No: %s\nStudent: %s (PIN: %s)\nCategory: %s\nSubject: %s\n\nDescription:\n%s\n\n"
                                + "Please review and respond via the PolyConnect HOD Dashboard.\n\n— TG SBTET PolyConnect Portal",
                        hod.getFullName(), collegeName, branchCode,
                        complaint.getTicketNumber(), student.getFullName(), student.getPin(),
                        complaint.getCategory(), complaint.getSubject(), complaint.getDescription()
                );
                String html = "<div style='font-family:Arial,sans-serif;border:1px solid #cbd5e1;padding:18px;max-width:620px'>"
                        + "<h2 style='color:#0b3d63;margin:0 0 12px'>TG SBTET PolyConnect — Student Support Ticket</h2>"
                        + "<p><strong>Ticket Number:</strong> " + escape(complaint.getTicketNumber()) + "<br/>"
                        + "<strong>Student:</strong> " + escape(student.getFullName()) + " (PIN: " + escape(student.getPin()) + ")<br/>"
                        + "<strong>Department:</strong> " + escape(branchCode) + " — " + escape(collegeName) + "<br/>"
                        + "<strong>Category:</strong> " + escape(complaint.getCategory()) + "</p>"
                        + "<p><strong>Subject:</strong> " + escape(complaint.getSubject()) + "</p>"
                        + "<div style='background:#f4f8fc;padding:12px;border-left:4px solid #1b75bb'>"
                        + escape(complaint.getDescription()) + "</div>"
                        + "<p style='font-size:12px;color:#52606d;margin-top:16px'>Log into your PolyConnect HOD Dashboard to review and respond.</p>"
                        + "</div>";

                emailOutboxService.enqueueEmail(hod.getEmail(), subject, text, html, "COMPLAINT_HOD_ALERT");
                queued = true;
            }

            oneAlertService.dispatchToUser(
                    hod,
                    new OneAlertRequest(
                            "New Student Complaint [" + complaint.getTicketNumber() + "]",
                            student.getFullName() + " (" + student.getPin() + ") filed: " + complaint.getSubject(),
                            OneAlertCategory.COLLEGE,
                            NotificationPriority.HIGH,
                            InformationVerificationStatus.VERIFIED,
                            "/hod/dashboard",
                            null,
                            "COMPLAINT_TICKET",
                            complaint.getId(),
                            "HOD_COMPLAINT_" + complaint.getId(),
                            false,
                            null
                    )
            );
        } catch (Exception ex) {
            log.warn("HOD alert failed for complaint {}: {}", complaint.getTicketNumber(), ex.getMessage());
        }
        return queued;
    }

    private ComplaintViewDto toDto(StudentComplaint c, Student st) {
        return new ComplaintViewDto(
                c.getId(),
                c.getTicketNumber(),
                c.getStudentId(),
                st != null ? st.getFullName() : "Student",
                st != null ? st.getPin() : "—",
                st != null ? st.getEmail() : null,
                st != null && st.getBranch() != null ? st.getBranch().getCode() : null,
                st != null && st.getCollege() != null ? st.getCollege().getName() : null,
                c.getCategory(),
                c.getSubject(),
                c.getDescription(),
                c.getStatus(),
                c.getHodResponse(),
                c.isHodEmailNotified(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                c.getResolvedAt()
        );
    }

    private static String generateTicketNumber() {
        int rand = 1000 + new Random().nextInt(9000);
        return "PC-GRV-" + Year.now().getValue() + "-" + rand + "-" + (System.currentTimeMillis() % 100);
    }

    private static String truncate(String val, int max) {
        return val.length() <= max ? val : val.substring(0, max);
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
