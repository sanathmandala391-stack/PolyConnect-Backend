package com.polyconnect.controller;

import com.polyconnect.service.AttendanceAutomationService;
import com.polyconnect.service.ResultAutomationService;
import com.polyconnect.service.SbtetResilienceSyncService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/automation")
public class AutomationController {

    private final AttendanceAutomationService attendanceAutomationService;
    private final ResultAutomationService resultAutomationService;

    @Autowired(required = false)
    private SbtetResilienceSyncService sbtetResilienceSyncService;

    @Value("${polyconnect.automation.secret:${automation.secret:}}")
    private String automationSecret;

    public AutomationController(
            AttendanceAutomationService attendanceAutomationService,
            ResultAutomationService resultAutomationService
    ) {
        this.attendanceAutomationService = attendanceAutomationService;
        this.resultAutomationService = resultAutomationService;
    }

    @PostMapping("/attendance")
    public ResponseEntity<?> runAttendanceAutomation(
            @RequestHeader(value = "X-Automation-Secret", required = false) String headerSecret,
            @RequestParam(value = "secret", required = false) String paramSecret) {

        ResponseEntity<?> authError = verifySecret(headerSecret, paramSecret);
        if (authError != null) return authError;

        AttendanceAutomationService.AttendanceAutomationResult result =
                attendanceAutomationService.processAndPrepareEmails();

        return ResponseEntity.ok(result);
    }

    @PostMapping("/results")
    public ResponseEntity<?> runResultsAutomation(
            @RequestHeader(value = "X-Automation-Secret", required = false) String headerSecret,
            @RequestParam(value = "secret", required = false) String paramSecret,
            @RequestParam(value = "sendLatestOnFirstScan", defaultValue = "true") boolean sendLatestOnFirstScan,
            @RequestParam(value = "sendDirect", defaultValue = "true") boolean sendDirect) {

        ResponseEntity<?> authError = verifySecret(headerSecret, paramSecret);
        if (authError != null) return authError;

        ResultAutomationService.ResultAutomationSummary summary =
                resultAutomationService.detectAndPrepareResultEmails(sendLatestOnFirstScan, sendDirect);

        return ResponseEntity.ok(summary);
    }

    @PostMapping("/sbtet-sync")
    public ResponseEntity<?> runGlobalSbtetSnapshotSync(
            @RequestHeader(value = "X-Automation-Secret", required = false) String headerSecret,
            @RequestParam(value = "secret", required = false) String paramSecret) {

        ResponseEntity<?> authError = verifySecret(headerSecret, paramSecret);
        if (authError != null) return authError;

        if (sbtetResilienceSyncService == null) {
            return ResponseEntity.ok(Map.of("status", "UNAVAILABLE"));
        }
        return ResponseEntity.ok(sbtetResilienceSyncService.syncAllGlobalFeeds());
    }

    private ResponseEntity<?> verifySecret(String headerSecret, String paramSecret) {
        String providedSecret = headerSecret != null ? headerSecret : paramSecret;
        if (automationSecret != null && !automationSecret.isBlank()) {
            if (providedSecret == null || !providedSecret.trim().equals(automationSecret.trim())) {
                return ResponseEntity.status(401).body(Map.of(
                        "status", "UNAUTHORIZED",
                        "message", "Invalid or missing X-Automation-Secret"
                ));
            }
        }
        return null;
    }
}
