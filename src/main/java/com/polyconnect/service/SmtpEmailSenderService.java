package com.polyconnect.service;

import com.polyconnect.dto.SmtpDeliveryResult;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;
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
            return sendUsingSender(mailSender, senderAddr, recipient, safeSubject, safeText, htmlContent, startNanos);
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
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            // Automatic fallback from port 465 SSL to port 587 STARTTLS when a connection/timeout occurs.
            if (isConnectionFailure(msg) && mailSender instanceof JavaMailSenderImpl primaryImpl && primaryImpl.getPort() != 587) {
                try {
                    JavaMailSenderImpl fallback = buildStartTls587Fallback(primaryImpl);
                    return sendUsingSender(fallback, senderAddr, recipient, safeSubject, safeText, htmlContent, startNanos);
                } catch (Exception fallbackEx) {
                    long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
                    return SmtpDeliveryResult.failed(
                        latencyMs,
                        true,
                        "SMTP_TRANSIENT_ERROR",
                        "Gmail SMTP delivery error (465 & 587 fallback failed): " + sanitizeError(fallbackEx.getMessage())
                    );
                }
            }
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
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

    private SmtpDeliveryResult sendUsingSender(
        JavaMailSender sender,
        String senderAddr,
        String recipient,
        String safeSubject,
        String safeText,
        String htmlContent,
        long startNanos
    ) throws Exception {
        MimeMessage mimeMessage = sender.createMimeMessage();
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

        sender.send(mimeMessage);
        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;

        String msgId = null;
        try {
            msgId = mimeMessage.getMessageID();
        } catch (Exception ignored) {
            // Message-ID header is optional on mocked MimeMessage instances
        }
        return SmtpDeliveryResult.accepted(msgId, latencyMs);
    }

    private JavaMailSenderImpl buildStartTls587Fallback(JavaMailSenderImpl primary) {
        JavaMailSenderImpl fallback = new JavaMailSenderImpl();
        fallback.setHost(primary.getHost() != null ? primary.getHost() : "smtp.gmail.com");
        fallback.setPort(587);
        fallback.setDefaultEncoding(StandardCharsets.UTF_8.name());
        fallback.setUsername(mailUsername);
        fallback.setPassword(mailPassword);
        Properties props = fallback.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "8000");
        props.put("mail.smtp.writetimeout", "8000");
        props.put("mail.smtp.quitwait", "false");
        props.put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3");
        return fallback;
    }

    private static boolean isConnectionFailure(String message) {
        String lower = message != null ? message.toLowerCase(Locale.ROOT) : "";
        return lower.contains("couldn't connect")
            || lower.contains("connect timed out")
            || lower.contains("connection timed out")
            || lower.contains("connection refused")
            || lower.contains("mailconnectexception");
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
