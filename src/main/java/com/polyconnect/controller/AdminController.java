package com.polyconnect.controller;

import com.polyconnect.entity.*;
import com.polyconnect.repository.*;
import com.polyconnect.security.CustomUserDetailsService;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.DashboardService;
import com.polyconnect.service.HodApprovalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    public record StudentAdminDTO(
            Long id,
            String pin,
            String fullName,
            String email,
            String phoneNumber,
            String collegeCode,
            String collegeName,
            String branchCode,
            String branchName,
            String currentSemester,
            Double attendancePercentage,
            String status,
            Boolean active
    ) {}

    public record HodAdminDTO(
            Long id,
            String employeeId,
            String fullName,
            String email,
            String phoneNumber,
            String collegeCode,
            String collegeName,
            String branchCode,
            String branchName,
            String qualification,
            String approvalStatus,
            String status,
            Boolean active
    ) {}

    public record AccessActionRequest(
            String targetType,
            String identifier,
            String email,
            String fullName,
            String reason,
            String category,
            String duration
    ) {}

    private final DashboardService dashboardService;
    private final HodApprovalService hodApprovalService;
    private final UserRepository userRepository;
    private final StudentRepository studentRepository;
    private final HodRepository hodRepository;
    private final CustomUserDetailsService userDetailsService;

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:no-reply@polyconnect.edu.in}")
    private String fromEmail;

    public AdminController(
            DashboardService dashboardService,
            HodApprovalService hodApprovalService,
            UserRepository userRepository,
            StudentRepository studentRepository,
            HodRepository hodRepository,
            CustomUserDetailsService userDetailsService
    ) {
        this.dashboardService = dashboardService;
        this.hodApprovalService = hodApprovalService;
        this.userRepository = userRepository;
        this.studentRepository = studentRepository;
        this.hodRepository = hodRepository;
        this.userDetailsService = userDetailsService;
    }

    @GetMapping("/dashboard")
    public ResponseEntity<Map<String, Object>> getAdminDashboard() {
        return ResponseEntity.ok(dashboardService.getAdminDashboard());
    }

    @GetMapping("/approvals/hod/pending")
    public ResponseEntity<List<HodApproval>> getPendingHodApprovals() {
        return ResponseEntity.ok(hodApprovalService.getPendingHodApprovals());
    }

    @PostMapping("/approvals/hod/{id}/decision")
    public ResponseEntity<HodApproval> decideHodApproval(
            @PathVariable Long id,
            @RequestParam boolean approve,
            @RequestParam(required = false, defaultValue = "") String reason
    ) {
        User admin = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        return ResponseEntity.ok(hodApprovalService.decideHodApproval(id, approve, reason, admin));
    }

    /**
     * Paginated Student list with single-query JOIN FETCH (eliminates 20,000+ N+1 queries).
     */
    @GetMapping("/students")
    @Transactional(readOnly = true)
    public ResponseEntity<List<StudentAdminDTO>> getAllStudents(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "200") int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 500);
        List<StudentAdminDTO> list = studentRepository.findAllWithOrg(PageRequest.of(safePage, safeSize))
            .stream()
            .map(s -> {
                boolean isActive = s.isActive();
                String status = isActive ? "ACTIVE" : "SUSPENDED";
                double attPct = s.getExamEligibilityPercentage() != null
                    ? s.getExamEligibilityPercentage().doubleValue()
                    : 0.0;
                return new StudentAdminDTO(
                    s.getId(),
                    s.getPin(),
                    s.getFullName() != null ? s.getFullName() : s.getPin(),
                    s.getEmail() != null ? s.getEmail() : "",
                    s.getPhoneNumber() != null ? s.getPhoneNumber() : "",
                    s.getCollege() != null ? s.getCollege().getCode() : "",
                    s.getCollege() != null ? s.getCollege().getName() : "",
                    s.getBranch() != null ? s.getBranch().getCode() : "",
                    s.getBranch() != null ? s.getBranch().getName() : "",
                    s.getCurrentSemester() != null ? String.valueOf(s.getCurrentSemester()) : "1",
                    attPct,
                    status,
                    isActive
                );
            })
            .toList();
        return ResponseEntity.ok(list);
    }

    /**
     * Paginated HOD list with single-query JOIN FETCH (eliminates N+1 queries).
     */
    @GetMapping("/hods")
    @Transactional(readOnly = true)
    public ResponseEntity<List<HodAdminDTO>> getAllHods(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "200") int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 500);
        List<HodAdminDTO> list = hodRepository.findAllWithOrg(PageRequest.of(safePage, safeSize))
            .stream()
            .map(h -> {
                boolean isActive = h.isActive();
                String status = isActive ? "ACTIVE" : "SUSPENDED";
                return new HodAdminDTO(
                    h.getId(),
                    h.getEmployeeId(),
                    h.getFullName() != null ? h.getFullName() : "Faculty Head",
                    h.getEmail() != null ? h.getEmail() : "",
                    h.getPhoneNumber() != null ? h.getPhoneNumber() : "",
                    h.getCollege() != null ? h.getCollege().getCode() : "",
                    h.getCollege() != null ? h.getCollege().getName() : "",
                    h.getBranch() != null ? h.getBranch().getCode() : "",
                    h.getBranch() != null ? h.getBranch().getName() : "",
                    h.getQualification() != null ? h.getQualification() : "",
                    h.getStatus() != null ? h.getStatus().name() : "APPROVED",
                    status,
                    isActive
                );
            })
            .toList();
        return ResponseEntity.ok(list);
    }

    @GetMapping("/incidents")
    public ResponseEntity<List<Map<String, Object>>> getIncidents() {
        return ResponseEntity.ok(Collections.emptyList());
    }

    @PostMapping("/access/revoke")
    @Transactional
    public ResponseEntity<Map<String, String>> revokeAccess(@RequestBody AccessActionRequest request) {
        String identifier = request.identifier();
        User targetUser = userRepository.findByUsernameOrEmailWithOrg(identifier)
            .or(() -> (request.email() != null && !request.email().isBlank())
                ? userRepository.findByUsernameOrEmailWithOrg(request.email())
                : java.util.Optional.empty())
            .orElse(null);

        if (targetUser != null) {
            targetUser.setActive(false);
            userRepository.save(targetUser);
            userDetailsService.evictUserCache(targetUser.getUsername(), targetUser.getEmail());
        } else {
            userDetailsService.evictUserCache(identifier, request.email());
        }

        String targetEmail = request.email();
        String studentName = request.fullName() != null ? request.fullName() : identifier;

        if ((targetEmail == null || targetEmail.isBlank()) && targetUser != null) {
            targetEmail = targetUser.getEmail();
            studentName = targetUser.getFullName();
        }

        if (targetEmail != null && !targetEmail.isBlank()) {
            sendRevocationEmail(targetEmail, studentName, request);
        }

        return ResponseEntity.ok(Map.of("message", "Access revoked and notice emailed to " + identifier));
    }

    @PostMapping("/access/restore")
    @Transactional
    public ResponseEntity<Map<String, String>> restoreAccess(@RequestBody AccessActionRequest request) {
        String identifier = request.identifier();
        User targetUser = userRepository.findByUsernameOrEmailWithOrg(identifier)
            .or(() -> (request.email() != null && !request.email().isBlank())
                ? userRepository.findByUsernameOrEmailWithOrg(request.email())
                : java.util.Optional.empty())
            .orElse(null);

        if (targetUser != null) {
            targetUser.setActive(true);
            userRepository.save(targetUser);
            userDetailsService.evictUserCache(targetUser.getUsername(), targetUser.getEmail());
        } else {
            userDetailsService.evictUserCache(identifier, request.email());
        }

        String targetEmail = request.email();
        String studentName = request.fullName() != null ? request.fullName() : identifier;

        if ((targetEmail == null || targetEmail.isBlank()) && targetUser != null) {
            targetEmail = targetUser.getEmail();
            studentName = targetUser.getFullName();
        }

        if (targetEmail != null && !targetEmail.isBlank()) {
            sendRestorationEmail(targetEmail, studentName, request);
        }

        return ResponseEntity.ok(Map.of("message", "Access restored and confirmation email sent to " + identifier));
    }

    private void sendRevocationEmail(String toEmail, String name, AccessActionRequest req) {
        if (mailSender == null) {
            log.warn("JavaMailSender not configured; skipping revocation email");
            return;
        }
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(fromEmail);
            mail.setTo(toEmail.trim());
            mail.setSubject(" [URGENT] PolyConnect Portal Access Revoked - SBTET Disciplinary Notice");
            mail.setText("Dear Student (" + name + "),\n\n"
                    + "This is an official administrative notice from the State Board of Technical Education & Training (SBTET), Government of Telangana.\n\n"
                    + "Your access privileges to the PolyConnect Student Portal have been REVOKED due to a disciplinary order.\n\n"
                    + "--------------------------------------------------\n"
                    + "Disciplinary Order Details:\n"
                    + "• Student PIN: " + req.identifier() + "\n"
                    + "• Violation Category: " + req.category() + "\n"
                    + "• Enforcement Duration: " + req.duration() + "\n"
                    + "• Disciplinary Reason: " + req.reason() + "\n"
                    + "--------------------------------------------------\n\n"
                    + "You are currently barred from logging into the portal, downloading hall tickets, and accessing examination services.\n\n"
                    + "Please contact your Department HOD or College Principal immediately for inquiry proceedings.\n\n"
                    + "Regards,\n"
                    + "Controller of Examinations & Administration\n"
                    + "State Board of Technical Education & Training (SBTET), Telangana");
            mailSender.send(mail);
            log.info("Disciplinary Revocation Email sent to {}", toEmail);
        } catch (Exception e) {
            log.error("Failed to send revocation email to {}: {}", toEmail, e.getMessage());
        }
    }

    private void sendRestorationEmail(String toEmail, String name, AccessActionRequest req) {
        if (mailSender == null) {
            log.warn("JavaMailSender not configured; skipping restoration email");
            return;
        }
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(fromEmail);
            mail.setTo(toEmail.trim());
            mail.setSubject(" [APPROVED] PolyConnect Portal Access Restored - You Can Now Access Your Account");
            mail.setText("Dear Student (" + name + "),\n\n"
                    + "This is an official administrative notice from the State Board of Technical Education & Training (SBTET), Government of Telangana.\n\n"
                    + "Your access privileges to the PolyConnect Student Portal have been successfully RESTORED by the State Board Administrator.\n\n"
                    + "--------------------------------------------------\n"
                    + "Re-instatement Details:\n"
                    + "• Student PIN: " + req.identifier() + "\n"
                    + "• Privilege Status: ACTIVE / AUTHORIZED\n"
                    + "• Clearance Remarks: " + (req.reason() != null && !req.reason().isBlank() ? req.reason() : "Formal inquiry resolved and clearance issued.") + "\n"
                    + "--------------------------------------------------\n\n"
                    + "You can now log into your account, download hall tickets, and access all student services normally.\n\n"
                    + "Regards,\n"
                    + "Controller of Examinations & Administration\n"
                    + "State Board of Technical Education & Training (SBTET), Telangana");
            mailSender.send(mail);
            log.info("Access Restored Email sent to {}", toEmail);
        } catch (Exception e) {
            log.error("Failed to send restore email to {}: {}", toEmail, e.getMessage());
        }
    }
}
