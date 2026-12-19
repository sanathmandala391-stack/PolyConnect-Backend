package com.polyconnect.service;

import com.polyconnect.entity.StudentApproval;
import com.polyconnect.entity.User;
import com.polyconnect.entity.UserStatus;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.StudentApprovalRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.CustomUserDetailsService;
import com.polyconnect.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class StudentApprovalService {

    private static final Logger log = LoggerFactory.getLogger(StudentApprovalService.class);
    private static final String DEFAULT_FRONTEND_URL = "https://polyconnect-two.vercel.app";

    private final StudentApprovalRepository studentApprovalRepository;
    private final UserRepository userRepository;
    private final CustomUserDetailsService userDetailsService;
    private final EmailService emailService;
    private final String frontendUrl;

    public StudentApprovalService(
        StudentApprovalRepository studentApprovalRepository,
        UserRepository userRepository,
        CustomUserDetailsService userDetailsService
    ) {
        this(studentApprovalRepository, userRepository, userDetailsService, null, DEFAULT_FRONTEND_URL);
    }

    @Autowired
    public StudentApprovalService(
        StudentApprovalRepository studentApprovalRepository,
        UserRepository userRepository,
        CustomUserDetailsService userDetailsService,
        @Autowired(required = false) EmailService emailService,
        @Value("${polyconnect.portal.frontend-url:https://polyconnect-two.vercel.app}") String frontendUrl
    ) {
        this.studentApprovalRepository = studentApprovalRepository;
        this.userRepository = userRepository;
        this.userDetailsService = userDetailsService;
        this.emailService = emailService;
        this.frontendUrl = (frontendUrl != null && !frontendUrl.isBlank()) ? frontendUrl : DEFAULT_FRONTEND_URL;
    }

    /**
     * Retrieves pending student registration approvals strictly scoped to authenticated HOD's college and branch.
     */
    @Transactional(readOnly = true)
    public List<StudentApproval> getPendingStudentApprovalsForCurrentHod() {
        Long collegeId = TenantContext.getRequiredCollegeId();
        Long branchId = TenantContext.getRequiredBranchId();

        return studentApprovalRepository.findByCollegeIdAndBranchIdAndStatus(collegeId, branchId, UserStatus.PENDING);
    }

    @Transactional
    public StudentApproval decideStudentApproval(Long approvalId, boolean approve, String reason) {
        StudentApproval approval = studentApprovalRepository.findById(approvalId)
            .orElseThrow(() -> new ResourceNotFoundException("Student Approval request #" + approvalId + " not found."));

        // Multi-tenant isolation check: verify that this student belongs to the HOD's department
        TenantContext.validateHodScope(approval.getCollege().getId(), approval.getBranch().getId());

        boolean newlyApproved = approve && approval.getStatus() != UserStatus.APPROVED;

        User currentHod = TenantContext.getCurrentUser() != null ?
            userRepository.findById(TenantContext.getCurrentUser().getId()).orElse(null) : null;

        UserStatus newStatus = approve ? UserStatus.APPROVED : UserStatus.REJECTED;
        approval.setStatus(newStatus);
        approval.setDecidedBy(currentHod);
        approval.setDecisionReason(reason);
        approval.setDecidedAt(LocalDateTime.now());

        // Update student account status
        User student = approval.getStudent();
        student.setStatus(newStatus);

        // Automatically enable WhatsApp notifications when student is approved
        if (approve) {
            student.setWhatsappOptIn(true);
        }

        userRepository.save(student);
        userDetailsService.evictUserCache(student.getUsername(), student.getEmail());

        StudentApproval savedApproval = studentApprovalRepository.save(approval);

        if (newlyApproved) {
            scheduleApprovalEmail(student);
        }

        return savedApproval;
    }

    private void scheduleApprovalEmail(User student) {
        if (emailService == null || student == null) {
            return;
        }
        String recipientEmail = student.getEmail() != null ? student.getEmail().trim() : "";
        if (recipientEmail.isEmpty()) {
            return;
        }

        String studentName = (student.getFullName() != null && !student.getFullName().isBlank())
            ? student.getFullName().trim()
            : "Student";
        String pin = (student.getUsername() != null && !student.getUsername().isBlank())
            ? student.getUsername().trim()
            : "";
        String loginUrl = frontendUrl.replaceAll("/+$", "") + "/login";

        String subject = "PolyConnect Registration Approved";
        String pinDetails = pin.isEmpty()
            ? "Please login to your account using your registered credentials at:"
            : "Please login to your account using your PIN (" + pin + ") and password at:";
        String body = """
            Hello %s,

            Congratulations! Your registration has been successfully approved.
            %s
            %s

            Regards,
            PolyConnect
            """.formatted(studentName, pinDetails, loginUrl);

        Runnable sendTask = () -> {
            try {
                emailService.sendPlainTextEmail(recipientEmail, subject, body, "REGISTRATION_APPROVED");
            } catch (Exception ex) {
                log.warn("Failed to queue registration approval email for PIN {}: {}", pin, ex.getMessage());
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendTask.run();
                }
            });
        } else {
            sendTask.run();
        }
    }
}
