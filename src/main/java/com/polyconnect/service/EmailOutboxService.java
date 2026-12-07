package com.polyconnect.service;

import com.polyconnect.dto.SmtpDeliveryResult;
import com.polyconnect.entity.EmailOutbox;
import com.polyconnect.entity.EmailOutboxStatus;
import com.polyconnect.repository.EmailOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Manages short-lived database transactions for the persistent email_outbox table.
 * Network SMTP I/O must NEVER run inside these database transactions.
 */
@Service
public class EmailOutboxService {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxService.class);
    private static final int DEFAULT_MAX_RETRIES = 5;

    private final EmailOutboxRepository repository;

    public EmailOutboxService(EmailOutboxRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public EmailOutbox enqueueEmail(
        String recipient,
        String subject,
        String textContent,
        String htmlContent,
        String emailType
    ) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        EmailOutbox job = new EmailOutbox();
        job.setRecipient(recipient != null ? recipient.trim() : "");
        job.setSubject(truncate(subject != null ? subject.trim() : "POLYCONNECT Notification", 500));
        job.setTextContent(textContent);
        job.setHtmlContent(htmlContent);
        job.setEmailType((emailType != null && !emailType.isBlank()) ? truncate(emailType.trim().toUpperCase(), 64) : "GENERAL");
        job.setStatus(EmailOutboxStatus.PENDING);
        job.setRetryCount(0);
        job.setMaxRetries(DEFAULT_MAX_RETRIES);
        job.setNextRetryAt(now);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        EmailOutbox saved = repository.save(job);
        log.info(
            "EMAIL_JOB_CREATED jobId={} type={} recipient={} status={}",
            saved.getId(),
            saved.getEmailType(),
            maskEmail(saved.getRecipient()),
            saved.getStatus()
        );
        return saved;
    }

    @Transactional
    public Optional<EmailOutbox> claimJob(Long jobId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int claimed = repository.claimPendingJob(jobId, now);
        if (claimed != 1) {
            return Optional.empty();
        }
        return repository.findById(jobId);
    }

    @Transactional
    public void markSent(Long jobId, SmtpDeliveryResult result) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        repository.findById(jobId).ifPresent(job -> {
            job.setStatus(EmailOutboxStatus.SENT);
            job.setSentAt(now);
            job.setUpdatedAt(now);
            job.setLastError(null);
            if (result != null && result.messageId() != null) {
                job.setProviderMessageId(truncate(result.messageId(), 128));
            }
            repository.save(job);
        });
    }

    @Transactional
    public void markRetryOrFailed(Long jobId, SmtpDeliveryResult result, String errorDetail) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        repository.findById(jobId).ifPresent(job -> {
            int nextAttemptCount = job.getRetryCount() + 1;
            job.setRetryCount(nextAttemptCount);
            job.setUpdatedAt(now);
            job.setLastError(truncate(errorDetail != null ? errorDetail : "Delivery failed", 1000));

            boolean retryable = result != null && result.retryable() && nextAttemptCount < job.getMaxRetries();
            if (retryable) {
                long delaySeconds = computeBackoffSeconds(nextAttemptCount);
                LocalDateTime nextRetryAt = now.plusSeconds(delaySeconds);
                job.setStatus(EmailOutboxStatus.PENDING);
                job.setNextRetryAt(nextRetryAt);
                repository.save(job);
                log.warn(
                    "EMAIL_RETRY_SCHEDULED jobId={} type={} recipient={} retryCount={} nextRetryDelaySec={}",
                    job.getId(),
                    job.getEmailType(),
                    maskEmail(job.getRecipient()),
                    nextAttemptCount,
                    delaySeconds
                );
            } else {
                job.setStatus(EmailOutboxStatus.FAILED);
                repository.save(job);
                log.error(
                    "EMAIL_DELIVERY_FAILED jobId={} type={} recipient={} retryCount={} category={} error={}",
                    job.getId(),
                    job.getEmailType(),
                    maskEmail(job.getRecipient()),
                    nextAttemptCount,
                    result != null ? result.errorCategory() : "UNKNOWN",
                    job.getLastError()
                );
            }
        });
    }

    @Transactional
    public int recoverStaleProcessingJobs(int staleMinutes) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime staleBefore = now.minusMinutes(Math.max(1, staleMinutes));
        return repository.recoverStaleProcessingJobs(staleBefore, now);
    }

    @Transactional
    public Optional<EmailOutbox> requeueFailedJob(Long jobId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return repository.findById(jobId).map(job -> {
            job.setStatus(EmailOutboxStatus.PENDING);
            job.setRetryCount(0);
            job.setNextRetryAt(now);
            job.setUpdatedAt(now);
            job.setLastError(null);
            EmailOutbox saved = repository.save(job);
            log.info(
                "EMAIL_JOB_CREATED jobId={} type={} recipient={} status=PENDING requeuedByAdmin=true",
                saved.getId(),
                saved.getEmailType(),
                maskEmail(saved.getRecipient())
            );
            return saved;
        });
    }

    @Transactional(readOnly = true)
    public List<Long> findDueJobIds(int limit) {
        return repository.findDueIds(
            EmailOutboxStatus.PENDING,
            LocalDateTime.now(ZoneOffset.UTC),
            PageRequest.of(0, Math.max(1, Math.min(limit, 100)))
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSummaryStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        long pending = repository.countByStatus(EmailOutboxStatus.PENDING);
        long processing = repository.countByStatus(EmailOutboxStatus.PROCESSING);
        long sent = repository.countByStatus(EmailOutboxStatus.SENT);
        long failed = repository.countByStatus(EmailOutboxStatus.FAILED);

        stats.put("pending", pending);
        stats.put("processing", processing);
        stats.put("sent", sent);
        stats.put("failed", failed);
        stats.put("total", pending + processing + sent + failed);
        return stats;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getRecentJobsMetadata(EmailOutboxStatus statusFilter, int limit) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 50)));
        List<EmailOutbox> jobs = (statusFilter != null)
            ? repository.findByStatusOrderByCreatedAtDesc(statusFilter, page)
            : repository.findAllByOrderByCreatedAtDesc(page);

        return jobs.stream().map(job -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", job.getId());
            row.put("recipientMasked", maskEmail(job.getRecipient()));
            row.put("subject", job.getSubject());
            row.put("emailType", job.getEmailType());
            row.put("status", job.getStatus().name());
            row.put("retryCount", job.getRetryCount());
            row.put("maxRetries", job.getMaxRetries());
            row.put("createdAt", job.getCreatedAt());
            row.put("sentAt", job.getSentAt());
            row.put("nextRetryAt", job.getNextRetryAt());
            row.put("lastError", job.getLastError());
            row.put("providerMessageId", job.getProviderMessageId());
            return row;
        }).toList();
    }

    static long computeBackoffSeconds(int attemptCount) {
        int exponent = Math.max(0, Math.min(attemptCount - 1, 6));
        return Math.min(1800L, 15L * (1L << exponent));
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) return "***";
        int atIdx = email.indexOf('@');
        if (atIdx <= 1) return "***" + (atIdx >= 0 ? email.substring(atIdx) : "");
        return email.substring(0, Math.min(2, atIdx)) + "***" + email.substring(atIdx);
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) return null;
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }
}
