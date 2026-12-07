package com.polyconnect.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Configures non-blocking Gmail SMTP execution via JavaMailSender and a bounded async pool.
 */
@Configuration
@EnableAsync
public class EmailConfig {

    private static final Logger log = LoggerFactory.getLogger(EmailConfig.class);

    @Value("${spring.mail.host:smtp.gmail.com}")
    private String mailHost;

    @Value("${spring.mail.port:465}")
    private int mailPort;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    @Value("${polyconnect.mail.from:}")
    private String fromEmail;

    @Bean
    public JavaMailSender javaMailSender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(mailHost != null && !mailHost.isBlank() ? mailHost.trim() : "smtp.gmail.com");
        sender.setPort(mailPort > 0 ? mailPort : 465);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        String normalizedUser = mailUsername != null ? mailUsername.trim() : "";
        // Google App Passwords are often copied as 4x4 groups with spaces; strip whitespace safely.
        String normalizedPass = mailPassword != null ? mailPassword.replaceAll("\\s+", "") : "";
        sender.setUsername(normalizedUser);
        sender.setPassword(normalizedPass);

        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "8000");
        props.put("mail.smtp.writetimeout", "8000");
        // Skip waiting for Gmail's QUIT 221 reply to reduce per-email SMTP latency.
        props.put("mail.smtp.quitwait", "false");
        props.put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3");

        if (sender.getPort() == 465) {
            props.put("mail.transport.protocol", "smtps");
            props.put("mail.smtp.ssl.enable", "true");
            props.put("mail.smtp.socketFactory.port", "465");
            props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
            props.put("mail.smtp.socketFactory.fallback", "false");
        } else {
            props.put("mail.transport.protocol", "smtp");
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }

        return sender;
    }

    @Bean(name = "emailExecutor")
    public ThreadPoolTaskExecutor emailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(3);
        executor.setMaxPoolSize(6);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("emailExecutor-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        executor.initialize();
        return executor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logSmtpReadiness() {
        boolean hasUser = mailUsername != null && !mailUsername.isBlank();
        boolean hasPass = mailPassword != null && !mailPassword.replaceAll("\\s+", "").isBlank();
        String senderAddr = (fromEmail != null && !fromEmail.isBlank()) ? fromEmail.trim() : mailUsername;
        if (hasUser && hasPass) {
            log.info(
                "GMAIL_SMTP_READY host={} port={} senderConfigured={}",
                mailHost,
                mailPort,
                senderAddr != null && senderAddr.contains("@")
            );
        } else {
            log.warn(
                "GMAIL_SMTP_INCOMPLETE configured=false hasUsername={} hasPassword={} "
                    + "(Application booted safely; configure MAIL_USERNAME and MAIL_PASSWORD in backend .env.)",
                hasUser,
                hasPass
            );
        }
    }
}
