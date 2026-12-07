package com.polyconnect.service;

import com.polyconnect.dto.SmtpDeliveryResult;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * High-speed Gmail SMTP sender using Jakarta Mail MIME messages.
 * Never logs SMTP passwords, OTPs, or email body contents.
 */
@Service
public class SmtpEmailSenderService {

    private static final Pattern EMAIL_PATTERN =
        Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final JavaMailSender mailSender;
    private final String mailUsername;
    private final String mailPassword;
    private final String fromEmail;
    private final String senderName;

    public SmtpEmailSenderService(
        @Autowired(required = false) JavaMailSender mailSender,
        @Value("${spring.mail.username:}") String mailUsername,
        @Value("${spring.mail.password:}") String mailPassword,
        @Value("${polyconnect.mail.from:}") String fromEmail,
        @Value("${polyconnect.mail.sender-name:POLYCONNECT SBTET}") String senderName
    ) {
        this.mailSender = mailSender;
        this.mailUsername = mailUsername != null ? mailUsername.trim() : "";
        this.mailPassword = mailPassword != null ? mailPassword.replaceAll("\\s+", "") : "";
        this.fromEmail = fromEmail != null ? fromEmail.trim() : "";
        this.senderName = (senderName != null && !senderName.isBlank()) ? senderName.trim() : "POLYCONNECT SBTET";
    }

    public boolean isConfigured() {
        return mailSender != null && !mailUsername.isBlank() && !mailPassword.isBlank();
    }

    public String getEffectiveSenderEmail() {
        if (!fromEmail.isBlank() && fromEmail.contains("@")) return fromEmail;
        if (!mailUsername.isBlank() && mailUsername.contains("@")) return mailUsername;
        return "";
    }

    public String getSenderName() {
        return senderName;
    }

    public SmtpDeliveryResult send(
        String toEmail,
        String subject,
        String textContent,
        String htmlContent
    ) {
        if (!isConfigured()) {
            return SmtpDeliveryResult.failed(
                0L,
                false,
                "CONFIG_ERROR",
                "Gmail SMTP credentials (MAIL_USERNAME / MAIL_PASSWORD) are not configured."
            );
        }

        String recipient = toEmail != null ? toEmail.trim() : "";
        if (recipient.isEmpty() || !EMAIL_PATTERN.matcher(recipient).matches()) {
            return SmtpDeliveryResult.failed(
                0L,
                false,
                "INVALID_RECIPIENT",
                "Recipient email address is invalid."
            );
        }

        String senderAddr = getEffectiveSenderEmail();
        if (senderAddr.isEmpty()) {
            return SmtpDeliveryResult.failed(
                0L,
                false,
                "CONFIG_ERROR",
                "Sender email address is not configured."
            );
        }

        String safeSubject = (subject != null && !subject.isBlank()) ? subject.trim() : "POLYCONNECT Notification";
        String safeText = (textContent != null && !textContent.isBlank()) ? textContent : safeSubject;

        long startNanos = System.nanoTime();
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            boolean hasHtml = htmlContent != null && !htmlContent.isBlank();
            MimeMessageHelper helper = new MimeMessageHelper(
                mimeMessage,
                hasHtml,
                StandardCharsets.UTF_8.name()
            );
            helper.setFrom(senderAddr, senderName);
            helper.setTo(recipient);
            helper.setSubject(safeSubject);
            if (hasHtml) {
                helper.setText(safeText, htmlContent);
            } else {
                helper.setText(safeText, false);
            }

            mailSender.send(mimeMessage);
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;

            String msgId = null;
            try {
                msgId = mimeMessage.getMessageID();
            } catch (Exception ignored) {
                // Message-ID header is optional on mocked MimeMessage instances
            }
            return SmtpDeliveryResult.accepted(msgId, latencyMs);
        } catch (MailAuthenticationException ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            return SmtpDeliveryResult.failed(
                latencyMs,
                false,
                "AUTH_ERROR",
                "Gmail SMTP authentication failed. Verify MAIL_USERNAME and 16-character Google App Password."
            );
        } catch (MailParseException ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            return SmtpDeliveryResult.failed(
                latencyMs,
                false,
                "INVALID_MESSAGE",
                "SMTP message validation failed: " + sanitizeError(ex.getMessage())
            );
        } catch (MailSendException ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            boolean permanent = isPermanentSmtpFailure(msg);
            return SmtpDeliveryResult.failed(
                latencyMs,
                !permanent,
                permanent ? "PERMANENT_SMTP_ERROR" : "SMTP_TRANSIENT_ERROR",
                "Gmail SMTP delivery error: " + sanitizeError(msg)
            );
        } catch (Exception ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            return SmtpDeliveryResult.failed(
                latencyMs,
                true,
                "SMTP_ERROR",
                "Unexpected SMTP failure: " + sanitizeError(ex.getMessage())
            );
        }
    }

    private static boolean isPermanentSmtpFailure(String message) {
        String lower = message != null ? message.toLowerCase(Locale.ROOT) : "";
        return lower.contains("550 ")
            || lower.contains("553 ")
            || lower.contains("invalid address")
            || lower.contains("bad address")
            || lower.contains("recipient address rejected")
            || lower.contains("535 ");
    }

    private static String sanitizeError(String msg) {
        if (msg == null || msg.isBlank()) return "Unknown SMTP error";
        String cleaned = msg.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() > 300 ? cleaned.substring(0, 300) + "..." : cleaned;
    }
}
