package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * High-speed Gmail email sender using Jakarta Mail SMTP (465/587)
 * with optional HTTPS Port-443 Gmail Relay support for cloud hosts
 * (such as Render Free Tier) that block outbound SMTP ports 25/465/587.
 * Never logs SMTP passwords, relay secrets, OTPs, or email body contents.
 */
@Service
public class SmtpEmailSenderService {

    private static final Pattern EMAIL_PATTERN =
        Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final JavaMailSender mailSender;
    private final String mailUsername;
    private final String mailPassword;
    private final String fromEmail;
    private final String senderName;
    private final String httpsRelayUrl;
    private final String httpsRelaySecret;
    private final boolean httpsRelayPrimary;
    private final HttpClient httpClient;

    public SmtpEmailSenderService(
        JavaMailSender mailSender,
        String mailUsername,
        String mailPassword,
        String fromEmail,
        String senderName
    ) {
        this(mailSender, mailUsername, mailPassword, fromEmail, senderName, "", "", false, defaultHttpClient());
    }

    @Autowired
    public SmtpEmailSenderService(
        @Autowired(required = false) JavaMailSender mailSender,
        @Value("${spring.mail.username:}") String mailUsername,
        @Value("${spring.mail.password:}") String mailPassword,
        @Value("${polyconnect.mail.from:}") String fromEmail,
        @Value("${polyconnect.mail.sender-name:POLYCONNECT SBTET}") String senderName,
        @Value("${polyconnect.mail.https-relay.url:}") String httpsRelayUrl,
        @Value("${polyconnect.mail.https-relay.secret:}") String httpsRelaySecret,
        @Value("${polyconnect.mail.https-relay.primary:false}") boolean httpsRelayPrimary
    ) {
        this(mailSender, mailUsername, mailPassword, fromEmail, senderName, httpsRelayUrl, httpsRelaySecret, httpsRelayPrimary, defaultHttpClient());
    }

    SmtpEmailSenderService(
        JavaMailSender mailSender,
        String mailUsername,
        String mailPassword,
        String fromEmail,
        String senderName,
        String httpsRelayUrl,
        String httpsRelaySecret,
        boolean httpsRelayPrimary,
        HttpClient httpClient
    ) {
        this.mailSender = mailSender;
        this.mailUsername = mailUsername != null ? mailUsername.trim() : "";
        this.mailPassword = mailPassword != null ? mailPassword.replaceAll("\\s+", "") : "";
        this.fromEmail = fromEmail != null ? fromEmail.trim() : "";
        this.senderName = (senderName != null && !senderName.isBlank()) ? senderName.trim() : "POLYCONNECT SBTET";
        this.httpsRelayUrl = httpsRelayUrl != null ? httpsRelayUrl.trim() : "";
        this.httpsRelaySecret = httpsRelaySecret != null ? httpsRelaySecret.trim() : "";
        this.httpsRelayPrimary = httpsRelayPrimary;
        this.httpClient = httpClient != null ? httpClient : defaultHttpClient();
    }

    private static HttpClient defaultHttpClient() {
        return HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public boolean isSmtpConfigured() {
        return mailSender != null && !mailUsername.isBlank() && !mailPassword.isBlank();
    }

    public boolean isHttpsRelayConfigured() {
        return !httpsRelayUrl.isBlank()
            && (httpsRelayUrl.startsWith("https://") || httpsRelayUrl.startsWith("http://"));
    }

    public boolean isConfigured() {
        return isSmtpConfigured() || isHttpsRelayConfigured();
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
                "Gmail SMTP credentials (MAIL_USERNAME / MAIL_PASSWORD) or MAIL_HTTPS_RELAY_URL are not configured."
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
        if (senderAddr.isEmpty() && isSmtpConfigured()) {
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

        if ((httpsRelayPrimary || !isSmtpConfigured()) && isHttpsRelayConfigured()) {
            SmtpDeliveryResult relayRes = sendViaHttpsRelay(recipient, safeSubject, safeText, htmlContent, startNanos);
            if (relayRes.accepted() || !isSmtpConfigured() || !relayRes.retryable()) {
                return relayRes;
            }
        }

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
            if (isConnectionFailure(msg)) {
                Exception port587Error = null;
                if (mailSender instanceof JavaMailSenderImpl primaryImpl && primaryImpl.getPort() != 587) {
                    try {
                        JavaMailSenderImpl fallback = buildStartTls587Fallback(primaryImpl);
                        return sendUsingSender(fallback, senderAddr, recipient, safeSubject, safeText, htmlContent, startNanos);
                    } catch (Exception fallbackEx) {
                        port587Error = fallbackEx;
                    }
                }
                // Automatic Port-443 HTTPS Gmail Relay fallback when both 465 and 587 are blocked (e.g., Render Free Tier).
                if (isHttpsRelayConfigured()) {
                    return sendViaHttpsRelay(recipient, safeSubject, safeText, htmlContent, startNanos);
                }
                long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
                String detail = port587Error != null ? port587Error.getMessage() : msg;
                return SmtpDeliveryResult.failed(
                    latencyMs,
                    true,
                    "SMTP_CONNECTION_BLOCKED",
                    "Gmail SMTP ports 465/587 timed out (Render Free Tier blocks outbound SMTP ports; set MAIL_HTTPS_RELAY_URL for port 443 delivery): "
                        + sanitizeError(detail)
                );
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

    private SmtpDeliveryResult sendViaHttpsRelay(
        String recipient,
        String subject,
        String textContent,
        String htmlContent,
        long startNanos
    ) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            if (!httpsRelaySecret.isBlank()) {
                payload.put("secret", httpsRelaySecret);
            }
            payload.put("to", recipient);
            payload.put("subject", subject);
            payload.put("text", textContent);
            if (htmlContent != null && !htmlContent.isBlank()) {
                payload.put("html", htmlContent);
            }
            payload.put("senderName", senderName);
            payload.put("from", getEffectiveSenderEmail());

            String json = OBJECT_MAPPER.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(httpsRelayUrl))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            int status = response.statusCode();
            String body = response.body() != null ? response.body() : "";

            if (status >= 200 && status < 300) {
                String trimmed = body.trim();
                if (trimmed.startsWith("<") && trimmed.toLowerCase(Locale.ROOT).contains("accounts.google.com")) {
                    return SmtpDeliveryResult.failed(
                        latencyMs,
                        false,
                        "RELAY_AUTH_ERROR",
                        "HTTPS Gmail Relay returned Google Sign-In HTML. Deploy Web App with access set to 'Anyone'."
                    );
                }
                if (trimmed.startsWith("{")) {
                    JsonNode root = OBJECT_MAPPER.readTree(trimmed);
                    if (root.has("ok") && !root.path("ok").asBoolean(true)) {
                        String errMsg = root.path("error").asText("Relay rejected delivery");
                        boolean authErr = errMsg.toLowerCase(Locale.ROOT).contains("unauthorized")
                            || errMsg.toLowerCase(Locale.ROOT).contains("secret");
                        return SmtpDeliveryResult.failed(
                            latencyMs,
                            !authErr,
                            authErr ? "RELAY_AUTH_ERROR" : "RELAY_ERROR",
                            "HTTPS Gmail Relay error: " + sanitizeError(errMsg)
                        );
                    }
                    String msgId = root.path("messageId").asText("");
                    return SmtpDeliveryResult.accepted(
                        msgId.isBlank() ? "<https-relay@gmail.com>" : msgId,
                        latencyMs
                    );
                }
                return SmtpDeliveryResult.accepted("<https-relay@gmail.com>", latencyMs);
            }

            boolean retryable = status >= 500 || status == 429;
            return SmtpDeliveryResult.failed(
                latencyMs,
                retryable,
                retryable ? "RELAY_TRANSIENT_ERROR" : "RELAY_ERROR",
                "HTTPS Gmail Relay HTTP " + status + ": " + sanitizeError(body)
            );
        } catch (Exception ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            return SmtpDeliveryResult.failed(
                latencyMs,
                true,
                "RELAY_ERROR",
                "HTTPS Gmail Relay request failed: " + sanitizeError(ex.getMessage())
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
