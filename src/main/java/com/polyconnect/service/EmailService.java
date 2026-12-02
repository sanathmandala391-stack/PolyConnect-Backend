package com.polyconnect.service;

import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final RestTemplate restTemplate;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    @Value("${polyconnect.mail.from:sanathmandala391@gmail.com}")
    private String defaultFromEmail;

    @Value("${polyconnect.mail.brevo-api-key:${BREVO_API_KEY:}}")
    private String brevoApiKey;

    @Value("${polyconnect.mail.resend-api-key:${RESEND_API_KEY:}}")
    private String resendApiKey;

    public EmailService(
            @Autowired(required = false) JavaMailSender mailSender,
            RestTemplate restTemplate
    ) {
        this.mailSender = mailSender;
        this.restTemplate = restTemplate;
    }

    public boolean isEmailConfigured() {
        boolean hasBrevo = brevoApiKey != null && !brevoApiKey.isBlank();
        boolean hasResend = resendApiKey != null && !resendApiKey.isBlank();
        boolean hasSmtp = mailSender != null
                && mailUsername != null && !mailUsername.isBlank()
                && mailPassword != null && !mailPassword.isBlank();
        return hasBrevo || hasResend || hasSmtp;
    }

    private String resolveFromEmail() {
        if (mailUsername != null && !mailUsername.isBlank() && mailUsername.contains("@")) {
            return mailUsername.trim();
        }
        if (defaultFromEmail != null && !defaultFromEmail.isBlank()) {
            return defaultFromEmail.trim();
        }
        return "sanathmandala391@gmail.com";
    }

    public boolean sendEmail(String to, String subject, String content) {
        return sendEmail(to, subject, content, null);
    }

    public boolean sendEmail(String to, String subject, String textContent, String htmlContent) {
        if (to == null || to.trim().isEmpty() || !to.contains("@")) {
            log.warn("Invalid email address: {}", to);
            return false;
        }

        String recipient = to.trim();
        String senderEmail = resolveFromEmail();

        // 1. Try Brevo HTTP API (Port 443 - Never blocked on Render)
        if (brevoApiKey != null && !brevoApiKey.isBlank()) {
            try {
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.set("api-key", brevoApiKey.trim());

                Map<String, Object> payload = new HashMap<>();
                payload.put("sender", Map.of("email", senderEmail, "name", "PolyConnect SBTET"));
                payload.put("to", List.of(Map.of("email", recipient)));
                payload.put("subject", subject);
                if (textContent != null) payload.put("textContent", textContent);
                if (htmlContent != null && !htmlContent.isBlank()) payload.put("htmlContent", htmlContent);

                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);
                restTemplate.postForEntity("https://api.brevo.com/v3/smtp/email", request, String.class);
                log.info("Successfully sent email to {} via Brevo API", recipient);
                return true;
            } catch (Exception e) {
                log.warn("Brevo API send failed for {}: {}. Falling back...", recipient, e.getMessage());
            }
        }

        // 2. Try Resend HTTP API (Port 443)
        if (resendApiKey != null && !resendApiKey.isBlank()) {
            try {
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.setBearerAuth(resendApiKey.trim());

                Map<String, Object> payload = new HashMap<>();
                payload.put("from", "PolyConnect <onboarding@resend.dev>");
                payload.put("to", List.of(recipient));
                payload.put("subject", subject);
                if (textContent != null) payload.put("text", textContent);
                if (htmlContent != null && !htmlContent.isBlank()) payload.put("html", htmlContent);

                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);
                restTemplate.postForEntity("https://api.resend.com/emails", request, String.class);
                log.info("Successfully sent email to {} via Resend API", recipient);
                return true;
            } catch (Exception e) {
                log.warn("Resend API send failed for {}: {}. Falling back...", recipient, e.getMessage());
            }
        }

        // 3. Fallback to JavaMailSender (SMTP with SSL Port 465)
        if (mailSender == null || mailUsername == null || mailUsername.isBlank() || mailPassword == null || mailPassword.isBlank()) {
            log.warn("Email NOT sent to {}: configure BREVO_API_KEY, RESEND_API_KEY, or MAIL_USERNAME + MAIL_PASSWORD in backend .env / environment variables.", recipient);
            return false;
        }

        try {
            if (htmlContent != null && !htmlContent.isBlank()) {
                MimeMessage mimeMessage = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, StandardCharsets.UTF_8.name());
                helper.setFrom(senderEmail, "PolyConnect SBTET");
                helper.setTo(recipient);
                helper.setSubject(subject);
                helper.setText(textContent != null ? textContent : "", htmlContent);
                mailSender.send(mimeMessage);
            } else {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setFrom(senderEmail);
                message.setTo(recipient);
                message.setSubject(subject);
                message.setText(textContent != null ? textContent : "");
                mailSender.send(message);
            }
            log.info("Successfully sent email notification to {} via SMTP", recipient);
            return true;
        } catch (Exception e) {
            log.error("Failed to send email to {} via SMTP: {}", recipient, e.getMessage());
            return false;
        }
    }
}
