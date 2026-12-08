package com.polyconnect.service;

import com.polyconnect.dto.OneAlertDtos.*;
import com.polyconnect.entity.*;
import com.polyconnect.exception.TenantAccessDeniedException;
import com.polyconnect.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OneAlertServiceAndSecurityTest {

    private Student buildStudent(Long id, String pin, String collegeCode, String branchCode, String sem, String scheme) {
        College c = new College(collegeCode, "Poly " + collegeCode, "Loc", "Hyd");
        Branch b = new Branch(branchCode, branchCode + " Engg", branchCode);
        Student s = new Student();
        s.setId(id);
        s.setUsername(pin);
        s.setPin(pin);
        s.setEmail(pin.toLowerCase() + "@example.com");
        s.setCollege(c);
        s.setBranch(b);
        s.setCurrentSemester(sem);
        s.setSchemeCode(scheme);
        s.setStatus(UserStatus.APPROVED);
        return s;
    }

    @Test
    void targetsOnlyMatchingStudentsAndPreventsDuplicateNotifications() {
        StudentRepository studentRepo = mock(StudentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        NotificationRepository notifRepo = mock(NotificationRepository.class);
        NotificationPreferenceRepository prefRepo = mock(NotificationPreferenceRepository.class);
        StudentConsentRepository consentRepo = mock(StudentConsentRepository.class);
        NotificationOutboxRepository outboxRepo = mock(NotificationOutboxRepository.class);
        EmailService emailService = mock(EmailService.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);

        Student match = buildStudent(1L, "24047-CS-023", "047", "CS", "4SEM", "C24");
        Student wrongBranch = buildStudent(2L, "24047-EC-010", "047", "EC", "4SEM", "C24");
        Student wrongSem = buildStudent(3L, "23047-CS-005", "047", "CS", "6SEM", "C21");

        when(studentRepo.findAllApprovedWithOrg()).thenReturn(List.of(match, wrongBranch, wrongSem));
        when(prefRepo.findByUserId(anyLong())).thenAnswer(inv -> {
            NotificationPreference p = new NotificationPreference();
            p.setEmailEnabled(true);
            return Optional.of(p);
        });
        when(consentRepo.findByStudentId(anyLong())).thenAnswer(inv -> Optional.of(new StudentConsent()));
        when(notifRepo.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId(100L);
            return n;
        });
        when(outboxRepo.save(any(NotificationOutbox.class))).thenAnswer(inv -> inv.getArgument(0));
        when(auditRepo.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));
        when(emailService.sendEmail(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(true);

        // First call -> not duplicated yet; second call -> deduplicated
        when(notifRepo.existsByUserIdAndDedupKey(1L, "CIRC-2026-01"))
            .thenReturn(false)
            .thenReturn(true);

        NotificationService notifService = new NotificationService(notifRepo, mock(SimpMessagingTemplate.class));
        OneAlertService service = new OneAlertService(
            notifRepo,
            prefRepo,
            consentRepo,
            outboxRepo,
            new NotificationTargetingService(studentRepo, userRepo),
            notifService,
            emailService,
            new EmailTemplateService(),
            new AuditLogService(auditRepo)
        );

        TargetCriteria criteria = new TargetCriteria("047", "CS", "4SEM", "C24", "STUDENT");
        OneAlertRequest request = new OneAlertRequest(
            "Exam Fee Notice", "Pay before Friday", OneAlertCategory.EXAM, NotificationPriority.HIGH,
            InformationVerificationStatus.PUBLISHED, "/Fee/exam", "https://sbtet.telangana.gov.in",
            "EXAM", 55L, "CIRC-2026-01", true, null
        );

        OneAlertDispatchSummary run1 = service.dispatchTargeted(criteria, request);
        assertEquals(1, run1.matchedRecipients());
        assertEquals(1, run1.inAppDelivered());
        assertEquals(1, run1.emailQueued());
        assertEquals(0, run1.deduplicatedSkipped());

        OneAlertDispatchSummary run2 = service.dispatchTargeted(criteria, request);
        assertEquals(1, run2.matchedRecipients());
        assertEquals(0, run2.inAppDelivered());
        assertEquals(1, run2.deduplicatedSkipped());
    }

    @Test
    void enforcesCategoryOptOutConsentRulesAndNotificationOwnership() {
        StudentRepository studentRepo = mock(StudentRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        NotificationRepository notifRepo = mock(NotificationRepository.class);
        NotificationPreferenceRepository prefRepo = mock(NotificationPreferenceRepository.class);
        StudentConsentRepository consentRepo = mock(StudentConsentRepository.class);
        NotificationOutboxRepository outboxRepo = mock(NotificationOutboxRepository.class);
        EmailService emailService = mock(EmailService.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);

        Student student = buildStudent(10L, "24047-CS-010", "047", "CS", "4SEM", "C24");

        NotificationPreference pref = new NotificationPreference();
        pref.setCircularAlertsEnabled(false); // Opted out of circulars
        pref.setEmailEnabled(true);
        when(prefRepo.findByUserId(10L)).thenReturn(Optional.of(pref));

        StudentConsent consent = new StudentConsent();
        consent.setEmailAlertsConsent(false); // Explicitly opted out of non-critical emails
        when(consentRepo.findByStudentId(10L)).thenReturn(Optional.of(consent));
        when(notifRepo.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId(201L);
            return n;
        });
        when(outboxRepo.save(any(NotificationOutbox.class))).thenAnswer(inv -> inv.getArgument(0));

        NotificationService notifService = new NotificationService(notifRepo, mock(SimpMessagingTemplate.class));
        OneAlertService service = new OneAlertService(
            notifRepo, prefRepo, consentRepo, outboxRepo,
            new NotificationTargetingService(studentRepo, userRepo),
            notifService, emailService, new EmailTemplateService(), new AuditLogService(auditRepo)
        );

        // Normal circular skipped due to category preference
        var skipped = service.dispatchToUser(student, new OneAlertRequest(
            "Circular", "Details", OneAlertCategory.CIRCULAR, NotificationPriority.NORMAL,
            InformationVerificationStatus.PUBLISHED, null, null, null, null, "KEY-1", true, null
        ));
        assertTrue(skipped.preferenceSkipped());
        assertFalse(skipped.inAppSent());

        // Critical scholarship delivered in-app only? Wait critical bypasses consent check cleanly -> delivered
        var normalExam = service.dispatchToUser(student, new OneAlertRequest(
            "Scholarship Deadline", "Apply soon", OneAlertCategory.SCHOLARSHIP, NotificationPriority.NORMAL,
            InformationVerificationStatus.VERIFIED, null, null, null, null, "KEY-2", true, null
        ));
        assertTrue(normalExam.inAppSent());
        assertFalse(normalExam.emailQueued()); // Respects StudentConsent.emailAlertsConsent=false

        // Ownership enforcement test
        Notification ownedByStudent10 = new Notification(student, "Private", "Secret", "ATTENDANCE_ALERT", null);
        ownedByStudent10.setId(900L);
        when(notifRepo.findById(900L)).thenReturn(Optional.of(ownedByStudent10));

        assertThrows(
            TenantAccessDeniedException.class,
            () -> notifService.markAsReadForUser(900L, 999L)
        );
        assertDoesNotThrow(() -> notifService.markAsReadForUser(900L, 10L));
    }

    @Test
    void automationTelemetryTracksSuccessAndFailuresSafely() {
        AutomationJobRepository jobRepo = mock(AutomationJobRepository.class);
        AutomationExecutionLogRepository logRepo = mock(AutomationExecutionLogRepository.class);

        AutomationJob job = new AutomationJob();
        job.setJobCode("CIRCULAR_MONITOR");
        when(jobRepo.findByJobCode("CIRCULAR_MONITOR")).thenReturn(Optional.of(job));
        when(jobRepo.save(any(AutomationJob.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepo.save(any(AutomationExecutionLog.class))).thenAnswer(inv -> {
            AutomationExecutionLog l = inv.getArgument(0);
            if (l.getId() == null) l.setId(1L);
            return l;
        });

        AutomationTelemetryService telemetry = new AutomationTelemetryService(jobRepo, logRepo);

        String out = telemetry.runTracked("CIRCULAR_MONITOR", "Circular Monitor", "0 */30 * * * *", "ADMIN", () -> "OK");
        assertEquals("OK", out);
        assertEquals("SUCCESS", job.getStatus());

        assertThrows(IllegalStateException.class, () ->
            telemetry.runTracked("CIRCULAR_MONITOR", "Circular Monitor", "0 */30 * * * *", "ADMIN", () -> {
                throw new IllegalStateException("SBTET timeout");
            })
        );
        assertEquals("FAILED", job.getStatus());
        assertTrue(job.getLastError().contains("SBTET timeout"));
    }
}
