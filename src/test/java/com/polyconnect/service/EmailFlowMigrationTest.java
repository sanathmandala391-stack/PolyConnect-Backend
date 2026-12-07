package com.polyconnect.service;

import com.polyconnect.controller.AdminController;
import com.polyconnect.controller.AdminController.AccessActionRequest;
import com.polyconnect.controller.SeniorConnectController;
import com.polyconnect.entity.EmailOutbox;
import com.polyconnect.entity.Role;
import com.polyconnect.entity.Student;
import com.polyconnect.entity.UserStatus;
import com.polyconnect.repository.*;
import com.polyconnect.security.CustomUserDetailsService;
import com.polyconnect.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EmailFlowMigrationTest {

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void emailServicePersistsOtpOutboxWithBrandedHtmlSecurityNoticeAndDispatchesAsync() {
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);
        EmailOutboxService outboxService = mock(EmailOutboxService.class);
        EmailOutboxWorker worker = mock(EmailOutboxWorker.class);
        EmailTemplateService templates = new EmailTemplateService();

        when(smtp.isConfigured()).thenReturn(true);
        EmailOutbox saved = new EmailOutbox();
        saved.setId(301L);
        when(outboxService.enqueueEmail(anyString(), anyString(), anyString(), anyString(), eq("OTP_RESET")))
            .thenReturn(saved);

        EmailService emailService = new EmailService(smtp, outboxService, worker, templates);

        boolean queued = emailService.sendEmail(
            "student@example.com",
            "PolyConnect SBTET — Password Reset OTP (24047-CS-023)",
            "Name          : Sanath\nPIN / User ID : 24047-CS-023\nYour OTP      : 654321\n"
        );

        assertTrue(queued);
        var htmlCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxService).enqueueEmail(
            eq("student@example.com"),
            contains("Password Reset OTP"),
            contains("654321"),
            htmlCaptor.capture(),
            eq("OTP_RESET")
        );
        verify(worker).dispatchAsync(301L);

        String html = htmlCaptor.getValue();
        assertTrue(html.contains("#35A5F1"));
        assertTrue(html.contains("654321"));
        assertTrue(html.contains("Never share this OTP with anyone"));
    }

    @Test
    void passwordResetRejectsSendWhenSmtpUnconfiguredAndNeverExposesOtpInResponse() {
        UserRepository userRepo = mock(UserRepository.class);
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);
        EmailOutboxService outboxService = mock(EmailOutboxService.class);
        EmailOutboxWorker worker = mock(EmailOutboxWorker.class);
        EmailService emailService = new EmailService(smtp, outboxService, worker, new EmailTemplateService());
        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);

        when(smtp.isConfigured()).thenReturn(false);

        PasswordResetService resetService = new PasswordResetService(
            userRepo, new BCryptPasswordEncoder(), emailService, uds
        );

        IllegalStateException ex = assertThrows(
            IllegalStateException.class,
            () -> resetService.requestPasswordResetOtp("24047-CS-023", "student@example.com")
        );
        assertTrue(ex.getMessage().contains("MAIL_USERNAME"));

        when(smtp.isConfigured()).thenReturn(true);
        Student student = new Student();
        student.setId(10L);
        student.setUsername("24047-CS-023");
        student.setPin("24047-CS-023");
        student.setFullName("Sanath Kumar");
        student.setEmail("student@example.com");
        when(userRepo.findByUsernameOrEmailWithOrg("24047-CS-023")).thenReturn(Optional.of(student));

        EmailOutbox outbox = new EmailOutbox();
        outbox.setId(501L);
        when(outboxService.enqueueEmail(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(outbox);

        Map<String, Object> response = resetService.requestPasswordResetOtp("24047-CS-023", "student@example.com");
        assertEquals(true, response.get("success"));
        assertEquals("st***@example.com", response.get("maskedEmail"));
        assertFalse(response.containsKey("otp"));
    }

    @Test
    void adminControllerRoutesRevocationAndRestorationEmailsThroughAsyncEmailService() {
        DashboardService dashboard = mock(DashboardService.class);
        HodApprovalService hodApproval = mock(HodApprovalService.class);
        UserRepository userRepo = mock(UserRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        HodRepository hodRepo = mock(HodRepository.class);
        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
        EmailService emailService = mock(EmailService.class);

        when(emailService.isEmailConfigured()).thenReturn(true);
        when(emailService.sendEmail(anyString(), anyString(), anyString(), anyString(), eq("ADMIN_NOTICE")))
            .thenReturn(true);

        Student target = new Student();
        target.setId(77L);
        target.setUsername("24047-CS-023");
        target.setPin("24047-CS-023");
        target.setFullName("Sanath");
        target.setEmail("student@example.com");
        target.setStatus(UserStatus.APPROVED);

        when(userRepo.findByUsernameOrEmailWithOrg("24047-CS-023")).thenReturn(Optional.of(target));
        when(userRepo.save(any(Student.class))).thenAnswer(inv -> inv.getArgument(0));

        AdminController controller = new AdminController(
            dashboard, hodApproval, userRepo, studentRepo, hodRepo, uds, emailService, new EmailTemplateService()
        );

        AccessActionRequest revokeReq = new AccessActionRequest(
            "STUDENT", "24047-CS-023", "student@example.com", "Sanath", "Attendance check", "Policy", "7 days"
        );
        var revokeRes = controller.revokeAccess(revokeReq);
        assertEquals(200, revokeRes.getStatusCode().value());
        assertFalse(target.isActive());

        var restoreRes = controller.restoreAccess(revokeReq);
        assertEquals(200, restoreRes.getStatusCode().value());
        assertTrue(target.isActive());

        verify(emailService, times(2)).sendEmail(
            eq("student@example.com"),
            anyString(),
            anyString(),
            contains("#35A5F1"),
            eq("ADMIN_NOTICE")
        );
    }

    @Test
    void seniorConnectControllerReportsClearSmtpMessageWhenUnconfigured() {
        SeniorConnectService seniorService = mock(SeniorConnectService.class);
        UserRepository userRepo = mock(UserRepository.class);
        ChatRoomRepository roomRepo = mock(ChatRoomRepository.class);
        EmailService emailService = mock(EmailService.class);
        NotificationService notifService = mock(NotificationService.class);

        UserPrincipal principal = new UserPrincipal(
            5L, "junior", "junior@example.com", "pwd", Role.STUDENT, UserStatus.APPROVED,
            1L, "047", 1L, "CS", List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );

        Student junior = new Student();
        junior.setId(5L);
        junior.setFullName("Junior Student");
        junior.setEmail("junior@example.com");

        Student mentor = new Student();
        mentor.setId(6L);
        mentor.setFullName("Senior Mentor");
        mentor.setEmail("mentor@example.com");

        when(userRepo.findById(5L)).thenReturn(Optional.of(junior));
        when(userRepo.findById(6L)).thenReturn(Optional.of(mentor));
        when(emailService.isEmailConfigured()).thenReturn(false);

        SeniorConnectController controller = new SeniorConnectController(
            seniorService, userRepo, roomRepo, emailService, new EmailTemplateService(), notifService
        );

        var res = controller.notifyOfflineMentorDirect(6L, Map.of("message", "Need guidance"));
        assertEquals(200, res.getStatusCode().value());
        String notice = String.valueOf(res.getBody().get("notice"));
        assertTrue(notice.contains("MAIL_USERNAME"));
    }
}
