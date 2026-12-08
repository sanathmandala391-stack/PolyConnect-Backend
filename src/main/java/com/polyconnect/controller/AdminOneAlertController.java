package com.polyconnect.controller;

import com.polyconnect.dto.OneAlertDtos.*;
import com.polyconnect.entity.AuditLog;
import com.polyconnect.entity.AutomationExecutionLog;
import com.polyconnect.entity.AutomationJob;
import com.polyconnect.entity.InformationVerificationStatus;
import com.polyconnect.entity.NotificationOutbox;
import com.polyconnect.entity.NotificationPriority;
import com.polyconnect.entity.OneAlertCategory;
import com.polyconnect.repository.NotificationOutboxRepository;
import com.polyconnect.service.AuditLogService;
import com.polyconnect.service.AutomationTelemetryService;
import com.polyconnect.service.NotificationTargetingService;
import com.polyconnect.service.OneAlertService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin endpoints for POLYCONNECT OneAlert targeted broadcasts, delivery telemetry,
 * AutomationJob status/logs, and immutable AuditLog inspection.
 */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminOneAlertController {

    private final OneAlertService oneAlertService;
    private final NotificationTargetingService targetingService;
    private final NotificationOutboxRepository outboxRepository;
    private final AutomationTelemetryService telemetryService;
    private final AuditLogService auditLogService;

    public AdminOneAlertController(
        OneAlertService oneAlertService,
        NotificationTargetingService targetingService,
        NotificationOutboxRepository outboxRepository,
        AutomationTelemetryService telemetryService,
        AuditLogService auditLogService
    ) {
        this.oneAlertService = oneAlertService;
        this.targetingService = targetingService;
        this.outboxRepository = outboxRepository;
        this.telemetryService = telemetryService;
        this.auditLogService = auditLogService;
    }

    @PostMapping("/onealert/preview-count")
    public ResponseEntity<Map<String, Object>> previewTargetCount(@RequestBody TargetCriteria criteria) {
        int count = targetingService.resolveTargetUsers(criteria).size();
        return ResponseEntity.ok(Map.of(
            "matchedCount", count,
            "criteria", criteria.toSummary()
        ));
    }

    @PostMapping("/onealert/broadcast")
    public ResponseEntity<OneAlertDispatchSummary> sendTargetedBroadcast(
        @RequestBody AdminBroadcastRequest req
    ) {
        if (req.title() == null || req.title().isBlank() || req.message() == null || req.message().isBlank()) {
            throw new IllegalArgumentException("Title and message are required for OneAlert broadcast.");
        }
        TargetCriteria criteria = new TargetCriteria(
            req.collegeCode(),
            req.branchCode(),
            req.semester(),
            req.schemeCode(),
            req.targetRole()
        );
        OneAlertRequest alertReq = new OneAlertRequest(
            req.title().trim(),
            req.message().trim(),
            req.category() != null ? req.category() : OneAlertCategory.ACADEMIC,
            req.priority() != null ? req.priority() : NotificationPriority.NORMAL,
            req.verificationStatus() != null ? req.verificationStatus() : InformationVerificationStatus.PUBLISHED,
            req.actionUrl(),
            req.sourceUrl(),
            "ADMIN_ONEALERT",
            null,
            req.dedupKey(),
            Boolean.TRUE.equals(req.sendEmail()),
            null
        );
        return ResponseEntity.ok(oneAlertService.dispatchTargeted(criteria, alertReq));
    }

    @GetMapping("/onealert/outbox/stats")
    public ResponseEntity<Map<String, Object>> getOutboxStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("sent", outboxRepository.countByStatus("SENT"));
        stats.put("pending", outboxRepository.countByStatus("PENDING"));
        stats.put("failed", outboxRepository.countByStatus("FAILED"));
        stats.put("skipped", outboxRepository.countByStatus("SKIPPED"));
        return ResponseEntity.ok(stats);
    }

    @GetMapping("/onealert/outbox/recent")
    public ResponseEntity<List<NotificationOutbox>> getRecentOutbox(
        @RequestParam(defaultValue = "25") int limit
    ) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return ResponseEntity.ok(outboxRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, safeLimit)));
    }

    @GetMapping("/automation/jobs")
    public ResponseEntity<List<AutomationJob>> listAutomationJobs() {
        return ResponseEntity.ok(telemetryService.listJobs());
    }

    @GetMapping("/automation/logs")
    public ResponseEntity<List<AutomationExecutionLog>> listAutomationLogs(
        @RequestParam(required = false) String jobCode,
        @RequestParam(defaultValue = "30") int limit
    ) {
        return ResponseEntity.ok(telemetryService.listRecentLogs(jobCode, limit));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<List<AuditLog>> listAuditLogs(
        @RequestParam(required = false) String module,
        @RequestParam(defaultValue = "30") int limit
    ) {
        return ResponseEntity.ok(auditLogService.getRecentAuditLogs(module, limit));
    }
}
