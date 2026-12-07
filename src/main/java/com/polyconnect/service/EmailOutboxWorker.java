package com.polyconnect.service;

import com.polyconnect.dto.SmtpDeliveryResult;
import com.polyconnect.entity.EmailOutbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Executes claimed email_outbox jobs outside database transactions via Gmail SMTP
 * and drives fast scheduled retries on transient errors.
 */
@Service
public class EmailOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxWorker.class);
    private static final int RETRY_BATCH_SIZE = 25;
    private static final int STALE_LOCK_MINUTES = 5;

    private final EmailOutboxService outboxService;
    private final SmtpEmailSenderService smtpEmailSenderService;

    public EmailOutboxWorker(
        EmailOutboxService outboxService,
        SmtpEmailSenderService smtpEmailSenderService
    ) {
        this.outboxService = outboxService;
        this.smtpEmailSenderService = smtpEmailSenderService;
    }

    @Async("emailExecutor")
    public void dispatchAsync(Long jobId) {
        processJobSync(jobId);
    }

    public void processJobSync(Long jobId) {
        if (jobId == null) return;
        Optional<EmailOutbox> claimedOpt = outboxService.claimJob(jobId);
        if (claimedOpt.isEmpty()) {
            return;
        }

        EmailOutbox job = claimedOpt.get();
        int attemptNumber = job.getRetryCount() + 1;
        log.info(
            "EMAIL_JOB_STARTED jobId={} type={} recipient={} attempt={}",
            job.getId(),
            job.getEmailType(),
            EmailOutboxService.maskEmail(job.getRecipient()),
            attemptNumber
        );

        try {
            SmtpDeliveryResult result = smtpEmailSenderService.send(
                job.getRecipient(),
                job.getSubject(),
                job.getTextContent(),
                job.getHtmlContent()
            );

            if (result.accepted()) {
                log.info(
                    "EMAIL_SMTP_SUCCESS jobId={} type={} recipient={} latencyMs={} messageId={}",
                    job.getId(),
                    job.getEmailType(),
                    EmailOutboxService.maskEmail(job.getRecipient()),
                    result.latencyMs(),
                    result.messageId()
                );
                outboxService.markSent(job.getId(), result);
            } else {
                log.warn(
                    "EMAIL_SMTP_FAILURE jobId={} type={} recipient={} latencyMs={} retryable={} category={} error={}",
                    job.getId(),
                    job.getEmailType(),
                    EmailOutboxService.maskEmail(job.getRecipient()),
                    result.latencyMs(),
                    result.retryable(),
                    result.errorCategory(),
                    result.safeErrorMessage()
                );
                outboxService.markRetryOrFailed(job.getId(), result, result.safeErrorMessage());
            }
        } catch (Exception ex) {
            SmtpDeliveryResult unexpected = SmtpDeliveryResult.failed(
                0L,
                true,
                "WORKER_EXCEPTION",
                "Unexpected worker exception: " + ex.getClass().getSimpleName()
            );
            log.warn(
                "EMAIL_SMTP_FAILURE jobId={} type={} recipient={} retryable=true category=WORKER_EXCEPTION error={}",
                job.getId(),
                job.getEmailType(),
                EmailOutboxService.maskEmail(job.getRecipient()),
                unexpected.safeErrorMessage()
            );
            outboxService.markRetryOrFailed(job.getId(), unexpected, unexpected.safeErrorMessage());
        }
    }

    @Scheduled(fixedDelayString = "${polyconnect.mail.outbox.poll-delay-ms:15000}")
    public void processPendingRetries() {
        int recovered = outboxService.recoverStaleProcessingJobs(STALE_LOCK_MINUTES);
        if (recovered > 0) {
            log.warn("Recovered {} stale email_outbox PROCESSING jobs back to PENDING.", recovered);
        }

        if (!smtpEmailSenderService.isConfigured()) {
            return;
        }

        List<Long> dueIds = outboxService.findDueJobIds(RETRY_BATCH_SIZE);
        for (Long jobId : dueIds) {
            processJobSync(jobId);
        }
    }
}
