package com.polyconnect.controller;

import com.polyconnect.entity.FeedbackEntry;
import com.polyconnect.repository.FeedbackEntryRepository;
import com.polyconnect.security.UserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Stores portal feedback directly in TiDB/MySQL without triggering any emails.
 */
@RestController
@RequestMapping("/api")
public class FeedbackController {

    private final FeedbackEntryRepository feedbackRepository;

    public FeedbackController(FeedbackEntryRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    public record FeedbackSubmitRequest(String name, String email, String mobileNumber, String message) {}

    @PostMapping("/feedback")
    public ResponseEntity<Map<String, Object>> submitFeedback(
            @RequestBody FeedbackSubmitRequest request,
            Authentication authentication
    ) {
        String name = request != null && request.name() != null ? request.name().trim() : "";
        String email = request != null && request.email() != null ? request.email().trim() : "";
        String mobile = request != null && request.mobileNumber() != null ? request.mobileNumber().trim() : "";
        String message = request != null && request.message() != null ? request.message().trim() : "";

        if (name.isEmpty() || email.isEmpty() || mobile.isEmpty() || message.isEmpty()) {
            throw new IllegalArgumentException("Name, E-mail, Mobile Number, and Message are required.");
        }

        FeedbackEntry entry = new FeedbackEntry();
        entry.setName(truncate(name, 150));
        entry.setEmail(truncate(email, 180));
        entry.setMobileNumber(truncate(mobile, 30));
        entry.setMessage(message);
        entry.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));

        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal) {
            entry.setSubmittedByUserId(principal.getId());
        }

        FeedbackEntry saved = feedbackRepository.save(entry);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "id", saved.getId(),
                "message", "Thank you. Your feedback has been recorded."
        ));
    }

    @GetMapping("/admin/feedback")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<FeedbackEntry>> listFeedback() {
        return ResponseEntity.ok(feedbackRepository.findAllByOrderByCreatedAtDesc());
    }

    private static String truncate(String val, int maxLen) {
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }
}
