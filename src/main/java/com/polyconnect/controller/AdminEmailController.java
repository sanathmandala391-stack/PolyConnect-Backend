package com.polyconnect.controller;

import com.polyconnect.entity.EmailOutbox;
import com.polyconnect.entity.EmailOutboxStatus;
import com.polyconnect.service.EmailOutboxService;
import com.polyconnect.service.EmailOutboxWorker;
import com.polyconnect.service.SmtpEmailSenderService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin-only outbound email diagnostics and retry endpoints.
 * Never exposes SMTP passwords, email bodies, OTP codes, or unmasked student emails.
 */
@RestController
@RequestMapping("/api/admin/emails")
@PreAuthorize("hasRole('ADMIN')")
public class AdminEmailController {

    private final EmailOutboxService outboxService;
    private final EmailOutboxWorker outboxWorker;
    private final SmtpEmailSenderService smtpEmailSenderService;

    public AdminEmailController(
        EmailOutboxService outboxService,
        EmailOutboxWorker outboxWorker,
        SmtpEmailSenderService smtpEmailSenderService
    ) {
        this.outboxService = outboxService;
        this.outboxWorker = outboxWorker;
        this.smtpEmailSenderService = smtpEmailSenderService;
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getEmailStats() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("provider", "GMAIL_SMTP");
        body.put("configured", smtpEmailSenderService.isConfigured());
        body.put("senderConfigured", !smtpEmailSenderService.getEffectiveSenderEmail().isBlank());
        body.put("senderName", smtpEmailSenderService.getSenderName());
        body.put("outbox", outboxService.getSummaryStats());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/jobs")
    public ResponseEntity<List<Map<String, Object>>> getEmailJobs(
        @RequestParam(required = false) EmailOutboxStatus status,
        @RequestParam(defaultValue = "20") int limit
    ) {
        return ResponseEntity.ok(outboxService.getRecentJobsMetadata(status, limit));
    }

    @PostMapping("/jobs/{id}/retry")
    public ResponseEntity<Map<String, Object>> retryEmailJob(@PathVariable Long id) {
        EmailOutbox requeued = outboxService.requeueFailedJob(id).orElse(null);
        if (requeued == null) {
            return ResponseEntity.notFound().build();
        }
        outboxWorker.dispatchAsync(requeued.getId());
        return ResponseEntity.ok(Map.of(
            "success", true,
            "jobId", requeued.getId(),
            "status", requeued.getStatus().name(),
            "message", "Email job re-queued for asynchronous delivery via Gmail SMTP."
        ));
    }
}
