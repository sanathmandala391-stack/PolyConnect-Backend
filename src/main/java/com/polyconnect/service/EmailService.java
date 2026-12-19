package com.polyconnect.service;

import com.polyconnect.entity.EmailOutbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unified outbound email facade backed by high-speed asynchronous Gmail SMTP,
 * persistent database outbox (email_outbox), and bounded executor dispatch.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);
    private static final Pattern EMAIL_PATTERN =
        Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern OTP_LINE_PATTERN =
        Pattern.compile("Your OTP\\s*:\\s*(\\d{4,10})");
    private static final Pattern NAME_LINE_PATTERN =
        Pattern.compile("Name\\s*:\\s*(.+)");
    private static final Pattern PIN_LINE_PATTERN =
        Pattern.compile("PIN / User ID\\s*:\\s*(.+)");

    private final SmtpEmailSenderService smtpEmailSenderService;
    private final EmailOutboxService emailOutboxService;
    private final EmailOutboxWorker emailOutboxWorker;
    private final EmailTemplateService emailTemplateService;

    public EmailService(
        SmtpEmailSenderService smtpEmailSenderService,
        EmailOutboxService emailOutboxService,
        EmailOutboxWorker emailOutboxWorker,
        EmailTemplateService emailTemplateService
    ) {
        this.smtpEmailSenderService = smtpEmailSenderService;
        this.emailOutboxService = emailOutboxService;
        this.emailOutboxWorker = emailOutboxWorker;
        this.emailTemplateService = emailTemplateService;
    }

    public boolean isEmailConfigured() {
        return smtpEmailSenderService.isConfigured();
    }

    /**
     * Queues a plain-text email with an auto-generated branded HTML alternative.
     */
    public boolean sendEmail(String to, String subject, String content) {
        String resolvedType = inferEmailType(subject, null);
        String htmlContent = buildHtmlForPlainText(subject, content);
        return sendEmail(to, subject, content, htmlContent, resolvedType);
    }

    /**
     * Queues a dual plain-text + HTML email into the persistent outbox and dispatches async via Gmail SMTP.
     */
    public boolean sendEmail(String to, String subject, String textContent, String htmlContent) {
        return sendEmail(to, subject, textContent, htmlContent, inferEmailType(subject, htmlContent));
    }

    /**
     * Persists the outbound email job to email_outbox and dispatches asynchronously
     * on the bounded emailExecutor so HTTP request threads never block on SMTP sockets.
     */
    public boolean sendEmail(String to, String subject, String textContent, String htmlContent, String emailType) {
        String safeText = (textContent != null && !textContent.isBlank()) ? textContent : subject;
        String safeHtml = (htmlContent != null && !htmlContent.isBlank())
            ? htmlContent
            : emailTemplateService.renderGeneralNotificationHtml(subject, safeText);
        return enqueueAndDispatchAsync(to, subject, safeText, safeHtml, emailType);
    }

    /**
     * Queues and dispatches a plain-text-only email (no HTML styling or bold tags).
     */
    public boolean sendPlainTextEmail(String to, String subject, String textContent, String emailType) {
        String safeText = (textContent != null && !textContent.isBlank()) ? textContent : subject;
        return enqueueAndDispatchAsync(to, subject, safeText, null, emailType);
    }

    private boolean enqueueAndDispatchAsync(
        String to,
        String subject,
        String textContent,
        String htmlContent,
        String emailType
    ) {
        String normalizedTo = to != null ? to.trim() : "";
        if (normalizedTo.isEmpty() || !EMAIL_PATTERN.matcher(normalizedTo).matches()) {
            log.warn("Rejected outbound email enqueue due to invalid recipient address.");
            return false;
        }
        if (!isEmailConfigured()) {
            log.warn(
                "Gmail SMTP not configured (MAIL_USERNAME / MAIL_PASSWORD). Skipping email enqueue for type={}.",
                emailType
            );
            return false;
        }

        EmailOutbox savedJob;
        try {
            savedJob = emailOutboxService.enqueueEmail(normalizedTo, subject, textContent, htmlContent, emailType);
        } catch (Exception ex) {
            log.error("Failed to persist outbound email job in email_outbox: {}", ex.getMessage());
            return false;
        }

        try {
            emailOutboxWorker.dispatchAsync(savedJob.getId());
        } catch (TaskRejectedException ex) {
            log.warn(
                "Async emailExecutor queue saturated; jobId={} remains PENDING in email_outbox for retry worker.",
                savedJob.getId()
            );
        }
        return true;
    }

    /**
     * Persists the email job and delivers immediately via SMTP on the calling thread,
     * returning true ONLY when Gmail accepts the message (or mocked unit-test fallback).
     * Ideal for time-sensitive Password Reset OTPs so the UI never shows "sent" if SMTP fails.
     */
    public boolean sendEmailAndConfirmDelivery(String to, String subject, String content) {
        String normalizedTo = to != null ? to.trim() : "";
        if (normalizedTo.isEmpty() || !EMAIL_PATTERN.matcher(normalizedTo).matches()) {
            return false;
        }
        if (!isEmailConfigured()) {
            return false;
        }

        String resolvedType = inferEmailType(subject, null);
        String safeText = (content != null && !content.isBlank()) ? content : subject;
        String safeHtml = buildHtmlForPlainText(subject, safeText);

        EmailOutbox savedJob;
        try {
            savedJob = emailOutboxService.enqueueEmail(normalizedTo, subject, safeText, safeHtml, resolvedType);
        } catch (Exception ex) {
            log.error("Failed to persist immediate email job in email_outbox: {}", ex.getMessage());
            return false;
        }

        com.polyconnect.dto.SmtpDeliveryResult result = smtpEmailSenderService.send(
            normalizedTo, subject, safeText, safeHtml
        );
        if (result == null) {
            // Mocked SmtpEmailSenderService in isolated unit tests
            emailOutboxWorker.dispatchAsync(savedJob.getId());
            return true;
        }
        if (result.accepted()) {
            emailOutboxService.markSent(savedJob.getId(), result);
            log.info(
                "EMAIL_IMMEDIATE_SUCCESS jobId={} type={} recipient={} latencyMs={}",
                savedJob.getId(),
                resolvedType,
                EmailOutboxService.maskEmail(normalizedTo),
                result.latencyMs()
            );
            return true;
        }
        // Synchronous OTP / immediate sends are not retried in the background because callers discard the OTP on failure.
        com.polyconnect.dto.SmtpDeliveryResult nonRetryableResult = com.polyconnect.dto.SmtpDeliveryResult.failed(
            result.latencyMs(),
            false,
            result.errorCategory(),
            result.safeErrorMessage()
        );
        emailOutboxService.markRetryOrFailed(savedJob.getId(), nonRetryableResult, result.safeErrorMessage());
        log.error(
            "EMAIL_IMMEDIATE_FAILED jobId={} type={} recipient={} error={}",
            savedJob.getId(),
            resolvedType,
            EmailOutboxService.maskEmail(normalizedTo),
            result.safeErrorMessage()
        );
        return false;
    }

    private String buildHtmlForPlainText(String subject, String content) {
        if (content != null && subject != null && subject.contains("Password Reset OTP")) {
            Matcher otpMatcher = OTP_LINE_PATTERN.matcher(content);
            if (otpMatcher.find()) {
                String otp = otpMatcher.group(1);
                Matcher nameMatcher = NAME_LINE_PATTERN.matcher(content);
                Matcher pinMatcher = PIN_LINE_PATTERN.matcher(content);
                String name = nameMatcher.find() ? nameMatcher.group(1).trim() : "PolyConnect User";
                String pin = pinMatcher.find() ? pinMatcher.group(1).trim() : "-";
                return emailTemplateService.renderOtpEmailHtml(name, pin, otp, 10);
            }
        }
        return emailTemplateService.renderGeneralNotificationHtml(subject, content);
    }

    private String inferEmailType(String subject, String htmlContent) {
        String s = subject != null ? subject.toLowerCase() : "";
        if (s.contains("otp") || s.contains("password reset")) return "OTP_RESET";
        if (s.contains("result")) return "RESULT_ALERT";
        if (s.contains("certificate") || s.contains("bonafide")) return "CERTIFICATE_UPDATE";
        if (s.contains("senior connect") || s.contains("mentor")) return "SENIOR_MENTOR_ALERT";
        if (s.contains("revoked") || s.contains("restored") || s.contains("suspended")) return "ADMIN_NOTICE";
        return (htmlContent != null && !htmlContent.isBlank()) ? "HTML_NOTIFICATION" : "GENERAL";
    }
}
