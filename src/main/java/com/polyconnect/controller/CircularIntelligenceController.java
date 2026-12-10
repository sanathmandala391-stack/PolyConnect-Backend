package com.polyconnect.controller;

import com.polyconnect.entity.CircularIntelligenceLog;
import com.polyconnect.service.CircularIntelligenceService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
public class CircularIntelligenceController {

    private final CircularIntelligenceService circularIntelligenceService;

    public CircularIntelligenceController(CircularIntelligenceService circularIntelligenceService) {
        this.circularIntelligenceService = circularIntelligenceService;
    }

    @GetMapping("/api/sbtet/circulars/intelligence")
    public ResponseEntity<List<CircularIntelligenceLog>> getCircularIntelligence(
            @RequestParam(defaultValue = "50") int limit
    ) {
        return ResponseEntity.ok(circularIntelligenceService.getRecentIntelligence(limit));
    }

    @PostMapping("/api/admin/circulars/scan-now")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> scanNow(
            @RequestParam(defaultValue = "true") boolean broadcastEmail
    ) {
        return ResponseEntity.ok(circularIntelligenceService.scanAndSummarizeNewCirculars(broadcastEmail));
    }
}
