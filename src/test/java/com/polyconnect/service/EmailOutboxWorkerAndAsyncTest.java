package com.polyconnect.service;

import com.polyconnect.config.EmailConfig;
import com.polyconnect.controller.AdminEmailController;
import com.polyconnect.dto.SmtpDeliveryResult;
import com.polyconnect.entity.EmailOutbox;
import com.polyconnect.entity.EmailOutboxStatus;
import com.polyconnect.repository.EmailOutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EmailOutboxWorkerAndAsyncTest {

    @Test
    void bootsSafelyWithoutSmtpEnvVarsAndConfiguresBoundedFastExecutor() {
        EmailConfig config = new EmailConfig();
        assertDoesNotThrow(config::logSmtpReadiness);

        ThreadPoolTaskExecutor executor = config.emailExecutor();
        try {
            assertEquals(3, executor.getCorePoolSize());
            assertEquals(6, executor.getMaxPoolSize());
            assertEquals(200, executor.getQueueCapacity());
            assertEquals("emailExecutor-", executor.getThreadNamePrefix());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void workerDispatchesAsynchronouslyOnEmailExecutorAndMarksSent() throws Exception {
        EmailOutboxRepository repo = mock(EmailOutboxRepository.class);
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);
        EmailOutboxService outboxService = new EmailOutboxService(repo);
        EmailOutboxWorker worker = new EmailOutboxWorker(outboxService, smtp);

        EmailOutbox job = new EmailOutbox();
        job.setId(55L);
        job.setRecipient("student@example.com");
        job.setSubject("OTP Verification");
        job.setTextContent("Your OTP : 123456");
        job.setHtmlContent("<p>OTP</p>");
        job.setEmailType("OTP_RESET");
        job.setStatus(EmailOutboxStatus.PROCESSING);

        when(repo.claimPendingJob(eq(55L), any(LocalDateTime.class))).thenReturn(1);
        when(repo.findById(55L)).thenReturn(Optional.of(job));
        when(repo.save(any(EmailOutbox.class))).thenAnswer(inv -> inv.getArgument(0));

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> threadName = new AtomicReference<>();
        when(smtp.send(eq("student@example.com"), eq("OTP Verification"), anyString(), anyString()))
            .thenAnswer(inv -> {
                threadName.set(Thread.currentThread().getName());
                latch.countDown();
                return SmtpDeliveryResult.accepted("<msg-55@gmail.com>", 45L);
            });

        EmailConfig config = new EmailConfig();
        ThreadPoolTaskExecutor executor = config.emailExecutor();
        try {
            executor.execute(() -> worker.processJobSync(55L));
            assertTrue(latch.await(5, TimeUnit.SECONDS));
            Thread.sleep(50);
        } finally {
            executor.shutdown();
        }

        assertNotNull(threadName.get());
        assertTrue(threadName.get().startsWith("emailExecutor-"));
        assertEquals(EmailOutboxStatus.SENT, job.getStatus());
        assertEquals("<msg-55@gmail.com>", job.getProviderMessageId());
        assertNotNull(job.getSentAt());
        assertNull(job.getLastError());
    }

    @Test
    void transientErrorSchedulesExponentialBackoffAndAuthErrorStopsRetries() {
        EmailOutboxRepository repo = mock(EmailOutboxRepository.class);
        EmailOutboxService outboxService = new EmailOutboxService(repo);

        EmailOutbox transientJob = new EmailOutbox();
        transientJob.setId(1L);
        transientJob.setRecipient("retry@example.com");
        transientJob.setEmailType("RESULT_ALERT");
        transientJob.setMaxRetries(5);
        transientJob.setRetryCount(0);
        when(repo.findById(1L)).thenReturn(Optional.of(transientJob));
        when(repo.save(any(EmailOutbox.class))).thenAnswer(inv -> inv.getArgument(0));

        SmtpDeliveryResult transientErr = SmtpDeliveryResult.failed(20L, true, "SMTP_TRANSIENT_ERROR", "421 Try again");
        outboxService.markRetryOrFailed(1L, transientErr, transientErr.safeErrorMessage());

        assertEquals(EmailOutboxStatus.PENDING, transientJob.getStatus());
        assertEquals(1, transientJob.getRetryCount());
        assertTrue(transientJob.getNextRetryAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusSeconds(5)));

        transientJob.setRetryCount(4);
        outboxService.markRetryOrFailed(1L, transientErr, transientErr.safeErrorMessage());
        assertEquals(EmailOutboxStatus.FAILED, transientJob.getStatus());
        assertEquals(5, transientJob.getRetryCount());

        EmailOutbox authFailJob = new EmailOutbox();
        authFailJob.setId(2L);
        authFailJob.setRecipient("auth@example.com");
        authFailJob.setEmailType("OTP_RESET");
        authFailJob.setMaxRetries(5);
        authFailJob.setRetryCount(0);
        when(repo.findById(2L)).thenReturn(Optional.of(authFailJob));

        SmtpDeliveryResult authErr = SmtpDeliveryResult.failed(10L, false, "AUTH_ERROR", "Invalid App Password");
        outboxService.markRetryOrFailed(2L, authErr, authErr.safeErrorMessage());

        assertEquals(EmailOutboxStatus.FAILED, authFailJob.getStatus());
        assertEquals(1, authFailJob.getRetryCount());
    }

    @Test
    void skipsExecutionIfAnotherInstanceAlreadyClaimedJob() {
        EmailOutboxRepository repo = mock(EmailOutboxRepository.class);
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);
        EmailOutboxService outboxService = new EmailOutboxService(repo);
        EmailOutboxWorker worker = new EmailOutboxWorker(outboxService, smtp);

        when(repo.claimPendingJob(eq(99L), any(LocalDateTime.class))).thenReturn(0);

        worker.processJobSync(99L);

        verifyNoInteractions(smtp);
    }

    @Test
    void adminDiagnosticsEndpointMasksRecipientsAndOmitsEmailBodies() {
        EmailOutboxRepository repo = mock(EmailOutboxRepository.class);
        EmailOutboxService outboxService = new EmailOutboxService(repo);
        EmailOutboxWorker worker = mock(EmailOutboxWorker.class);
        SmtpEmailSenderService smtp = mock(SmtpEmailSenderService.class);

        when(smtp.isConfigured()).thenReturn(true);
        when(smtp.getEffectiveSenderEmail()).thenReturn("sender@gmail.com");
        when(smtp.getSenderName()).thenReturn("POLYCONNECT SBTET");

        EmailOutbox sensitiveJob = new EmailOutbox();
        sensitiveJob.setId(77L);
        sensitiveJob.setRecipient("sanathstudent@example.com");
        sensitiveJob.setSubject("PolyConnect SBTET — Password Reset OTP");
        sensitiveJob.setTextContent("Your OTP : 998877");
        sensitiveJob.setHtmlContent("<p>Secret OTP 998877</p>");
        sensitiveJob.setEmailType("OTP_RESET");
        sensitiveJob.setStatus(EmailOutboxStatus.SENT);

        when(repo.countByStatus(EmailOutboxStatus.PENDING)).thenReturn(1L);
        when(repo.countByStatus(EmailOutboxStatus.PROCESSING)).thenReturn(0L);
        when(repo.countByStatus(EmailOutboxStatus.SENT)).thenReturn(12L);
        when(repo.countByStatus(EmailOutboxStatus.FAILED)).thenReturn(2L);
        when(repo.findByStatusOrderByCreatedAtDesc(eq(EmailOutboxStatus.SENT), any(Pageable.class)))
            .thenReturn(List.of(sensitiveJob));

        AdminEmailController controller = new AdminEmailController(outboxService, worker, smtp);

        var statsRes = controller.getEmailStats();
        assertEquals(200, statsRes.getStatusCode().value());
        assertEquals("GMAIL_SMTP", statsRes.getBody().get("provider"));
        assertEquals(true, statsRes.getBody().get("configured"));

        var jobsRes = controller.getEmailJobs(EmailOutboxStatus.SENT, 20);
        assertEquals(200, jobsRes.getStatusCode().value());
        List<Map<String, Object>> rows = jobsRes.getBody();
        assertEquals(1, rows.size());
        assertEquals("sa***@example.com", rows.get(0).get("recipientMasked"));
        assertFalse(rows.get(0).containsKey("textContent"));
        assertFalse(rows.get(0).containsKey("htmlContent"));
        assertFalse(rows.get(0).toString().contains("998877"));
    }
}
