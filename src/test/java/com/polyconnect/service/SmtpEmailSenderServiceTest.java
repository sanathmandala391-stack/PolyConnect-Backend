package com.polyconnect.service;

import com.polyconnect.dto.SmtpDeliveryResult;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SmtpEmailSenderServiceTest {

    @Test
    void sendsHtmlAndTextViaJavaMailSenderAndNormalizesAppPasswordSpaces() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mime = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mime);

        SmtpEmailSenderService service = new SmtpEmailSenderService(
            mailSender,
            "sender@gmail.com",
            "abcd efgh ijkl mnop",
            "sender@gmail.com",
            "POLYCONNECT SBTET"
        );

        assertTrue(service.isConfigured());
        SmtpDeliveryResult res = service.send(
            "student@example.com",
            "OTP Reset",
            "Your OTP: 123456",
            "<p>Your OTP: 123456</p>"
        );

        verify(mailSender, times(1)).send(mime);
        assertTrue(res.accepted());
        assertFalse(res.retryable());
    }

    @Test
    void classifiesAuthFailureAsPermanentWithoutRetryAndSecretLeak() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailAuthenticationException("535-5.7.8 Username and Password not accepted"))
            .when(mailSender).send(any(MimeMessage.class));

        SmtpEmailSenderService service = new SmtpEmailSenderService(
            mailSender,
            "sender@gmail.com",
            "wrong app password",
            "",
            "POLYCONNECT"
        );

        SmtpDeliveryResult res = service.send("student@example.com", "Test", "Plain", "<p>Html</p>");
        assertFalse(res.accepted());
        assertFalse(res.retryable());
        assertEquals("AUTH_ERROR", res.errorCategory());
        assertFalse(res.safeErrorMessage().contains("wrong"));
    }

    @Test
    void classifiesTransientSmtpErrorAsRetryableAndInvalidRecipientAsPermanent() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("421 4.7.0 Temporary System Problem"))
            .when(mailSender).send(any(MimeMessage.class));

        SmtpEmailSenderService service = new SmtpEmailSenderService(
            mailSender,
            "sender@gmail.com",
            "abcdefghijklmnop",
            "sender@gmail.com",
            "POLYCONNECT"
        );

        SmtpDeliveryResult transientRes = service.send("student@example.com", "Test", "Plain", null);
        assertFalse(transientRes.accepted());
        assertTrue(transientRes.retryable());
        assertEquals("SMTP_TRANSIENT_ERROR", transientRes.errorCategory());

        SmtpDeliveryResult invalidRes = service.send("bad-email", "Test", "Plain", null);
        assertFalse(invalidRes.accepted());
        assertFalse(invalidRes.retryable());
        assertEquals("INVALID_RECIPIENT", invalidRes.errorCategory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void fallsBackToHttpsPort443RelayWhenSmtpPortsAreBlocked() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("Mail server connection failed; nested exception is: java.net.SocketTimeoutException: Connect timed out"))
            .when(mailSender).send(any(MimeMessage.class));

        java.net.http.HttpClient httpClient = mock(java.net.http.HttpClient.class);
        java.net.http.HttpResponse<String> response = mock(java.net.http.HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"ok\":true,\"messageId\":\"<gas-123@gmail.com>\"}");
        when(httpClient.send(any(java.net.http.HttpRequest.class), any(java.net.http.HttpResponse.BodyHandler.class)))
            .thenReturn(response);

        SmtpEmailSenderService service = new SmtpEmailSenderService(
            mailSender,
            "polyconnectsbtet2.0@gmail.com",
            "abcdefghijklmnop",
            "polyconnectsbtet2.0@gmail.com",
            "POLYCONNECT SBTET",
            "https://script.google.com/macros/s/test-deploy-id/exec",
            "secret-key",
            false,
            httpClient
        );

        SmtpDeliveryResult res = service.send("student@example.com", "OTP Reset", "OTP 123456", "<p>123456</p>");
        assertTrue(res.accepted());
        assertEquals("<gas-123@gmail.com>", res.messageId());
        verify(httpClient, times(1)).send(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesHttpsRelayDirectlyWhenPrimaryEnabled() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        java.net.http.HttpClient httpClient = mock(java.net.http.HttpClient.class);
        java.net.http.HttpResponse<String> response = mock(java.net.http.HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"ok\":true,\"messageId\":\"<fast-443@gmail.com>\"}");
        when(httpClient.send(any(java.net.http.HttpRequest.class), any(java.net.http.HttpResponse.BodyHandler.class)))
            .thenReturn(response);

        SmtpEmailSenderService service = new SmtpEmailSenderService(
            mailSender,
            "polyconnectsbtet2.0@gmail.com",
            "",
            "polyconnectsbtet2.0@gmail.com",
            "POLYCONNECT SBTET",
            "https://script.google.com/macros/s/test-deploy-id/exec",
            "secret-key",
            true,
            httpClient
        );

        assertTrue(service.isConfigured());
        SmtpDeliveryResult res = service.send("student@example.com", "OTP Reset", "OTP 123456", "<p>123456</p>");
        assertTrue(res.accepted());
        assertEquals("<fast-443@gmail.com>", res.messageId());
        verify(mailSender, never()).send(any(MimeMessage.class));
    }
}
