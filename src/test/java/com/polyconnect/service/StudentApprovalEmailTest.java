package com.polyconnect.service;

import com.polyconnect.entity.*;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.StudentApprovalRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.CustomUserDetailsService;
import com.polyconnect.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StudentApprovalEmailTest {

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    private void setAuthenticatedHod(Long hodId, Long collegeId, Long branchId) {
        College college = new College("047", "Govt Polytechnic", "Loc", "Hyd");
        college.setId(collegeId);
        Branch branch = new Branch("CS", "Computer Engineering", "CS");
        branch.setId(branchId);

        Hod hod = new Hod();
        hod.setId(hodId);
        hod.setUsername("hod.cs@example.com");
        hod.setEmail("hod.cs@example.com");
        hod.setPassword("hash");
        hod.setRole(Role.HOD);
        hod.setStatus(UserStatus.APPROVED);
        hod.setCollege(college);
        hod.setBranch(branch);

        UserPrincipal principal = UserPrincipal.create(hod);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    private StudentApproval buildPendingApproval(Long approvalId, Long collegeId, Long branchId) {
        College college = new College("047", "Govt Polytechnic", "Loc", "Hyd");
        college.setId(collegeId);
        Branch branch = new Branch("CS", "Computer Engineering", "CS");
        branch.setId(branchId);

        Student student = new Student();
        student.setId(25L);
        student.setUsername("24047-CS-023");
        student.setPin("24047-CS-023");
        student.setFullName("Sanath Kumar");
        student.setEmail("sanath.student@example.com");
        student.setStatus(UserStatus.PENDING);
        student.setCollege(college);
        student.setBranch(branch);

        StudentApproval approval = new StudentApproval(student, college, branch);
        approval.setId(approvalId);
        return approval;
    }

    @Test
    void approvesPendingStudentAndSendsPlainTextApprovalEmail() {
        setAuthenticatedHod(99L, 1L, 10L);

        StudentApprovalRepository approvalRepo = mock(StudentApprovalRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);
        EmailOutboxService outboxService = mock(EmailOutboxService.class);
        EmailOutboxWorker worker = mock(EmailOutboxWorker.class);

        when(smtp.isConfigured()).thenReturn(true);
        EmailOutbox outbox = new EmailOutbox();
        outbox.setId(777L);
        when(outboxService.enqueueEmail(anyString(), anyString(), anyString(), isNull(), eq("REGISTRATION_APPROVED")))
            .thenReturn(outbox);

        EmailService emailService = new EmailService(smtp, outboxService, worker, new EmailTemplateService());

        StudentApproval pending = buildPendingApproval(500L, 1L, 10L);
        when(approvalRepo.findById(500L)).thenReturn(Optional.of(pending));
        when(userRepo.findById(99L)).thenReturn(Optional.of(new Hod()));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(approvalRepo.save(any(StudentApproval.class))).thenAnswer(inv -> inv.getArgument(0));

        StudentApprovalService service = new StudentApprovalService(
            approvalRepo, userRepo, uds, emailService, "https://polyconnect-two.vercel.app"
        );

        StudentApproval result = service.decideStudentApproval(500L, true, "");

        assertEquals(UserStatus.APPROVED, result.getStatus());
        assertEquals(UserStatus.APPROVED, result.getStudent().getStatus());
        assertTrue(result.getStudent().isWhatsappOptIn());

        var bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxService).enqueueEmail(
            eq("sanath.student@example.com"),
            eq("PolyConnect Registration Approved"),
            bodyCaptor.capture(),
            isNull(),
            eq("REGISTRATION_APPROVED")
        );
        verify(worker).dispatchAsync(777L);

        String body = bodyCaptor.getValue();
        assertTrue(body.contains("Congratulations"));
        assertTrue(body.contains("successfully approved"));
        assertTrue(body.contains("Please login to your account"));
        assertTrue(body.contains("24047-CS-023"));
        assertTrue(body.contains("https://polyconnect-two.vercel.app/login"));
        assertFalse(body.contains("<b>") || body.contains("<strong>") || body.contains("**"));
    }

    @Test
    void doesNotSendEmailWhenRejectedOrAlreadyApprovedOrWrongHodScope() {
        setAuthenticatedHod(99L, 1L, 10L);

        StudentApprovalRepository approvalRepo = mock(StudentApprovalRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
        EmailService emailService = mock(EmailService.class);

        when(userRepo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(approvalRepo.save(any(StudentApproval.class))).thenAnswer(inv -> inv.getArgument(0));

        StudentApprovalService service = new StudentApprovalService(
            approvalRepo, userRepo, uds, emailService, "https://polyconnect-two.vercel.app"
        );

        // 1. Rejection should not send approval email
        StudentApproval pendingReject = buildPendingApproval(501L, 1L, 10L);
        when(approvalRepo.findById(501L)).thenReturn(Optional.of(pendingReject));
        service.decideStudentApproval(501L, false, "Invalid details");
        assertEquals(UserStatus.REJECTED, pendingReject.getStatus());

        // 2. Re-approving an already approved request should not send duplicate email
        StudentApproval alreadyApproved = buildPendingApproval(502L, 1L, 10L);
        alreadyApproved.setStatus(UserStatus.APPROVED);
        when(approvalRepo.findById(502L)).thenReturn(Optional.of(alreadyApproved));
        service.decideStudentApproval(502L, true, "");

        verifyNoInteractions(emailService);

        // 3. Cross-branch HOD is blocked
        StudentApproval otherBranch = buildPendingApproval(503L, 1L, 99L);
        when(approvalRepo.findById(503L)).thenReturn(Optional.of(otherBranch));
        assertThrows(TenantAccessDeniedException.class, () -> service.decideStudentApproval(503L, true, ""));
        verifyNoInteractions(emailService);
    }
}
