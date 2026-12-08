package com.polyconnect.controller;

import com.polyconnect.dto.OneAlertDtos.ConsentUpdateRequest;
import com.polyconnect.dto.OneAlertDtos.PreferenceUpdateRequest;
import com.polyconnect.entity.Notification;
import com.polyconnect.entity.NotificationPreference;
import com.polyconnect.entity.Student;
import com.polyconnect.entity.User;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.NotificationService;
import com.polyconnect.service.OneAlertService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final OneAlertService oneAlertService;
    private final UserRepository userRepository;
    private final StudentRepository studentRepository;

    @Autowired
    public NotificationController(
        NotificationService notificationService,
        OneAlertService oneAlertService,
        UserRepository userRepository,
        StudentRepository studentRepository
    ) {
        this.notificationService = notificationService;
        this.oneAlertService = oneAlertService;
        this.userRepository = userRepository;
        this.studentRepository = studentRepository;
    }

    @GetMapping
    public ResponseEntity<List<Notification>> getNotifications(
        @RequestParam(required = false) String category,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        Long userId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(notificationService.getUserNotifications(userId, category, page, size));
    }

    @GetMapping("/unread-count")
    public ResponseEntity<Map<String, Object>> getUnreadCount() {
        Long userId = TenantContext.getCurrentUser().getId();
        Map<String, Object> res = new HashMap<>();
        res.put("count", notificationService.getUnreadCount(userId));
        return ResponseEntity.ok(res);
    }

    @PatchMapping("/{id}/read")
    public ResponseEntity<Notification> markAsRead(@PathVariable Long id) {
        Long userId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(notificationService.markAsReadForUser(id, userId));
    }

    @PostMapping("/mark-all-read")
    public ResponseEntity<Map<String, Object>> markAllAsRead() {
        Long userId = TenantContext.getCurrentUser().getId();
        notificationService.markAllAsRead(userId);
        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        return ResponseEntity.ok(res);
    }

    @GetMapping("/preferences")
    public ResponseEntity<NotificationPreference> getMyPreferences() {
        Long userId = TenantContext.getCurrentUser().getId();
        User user = userRepository.findById(userId).orElseThrow();
        return ResponseEntity.ok(oneAlertService.getOrCreatePreferences(user));
    }

    @PutMapping("/preferences")
    public ResponseEntity<NotificationPreference> updateMyPreferences(
        @RequestBody PreferenceUpdateRequest request
    ) {
        Long userId = TenantContext.getCurrentUser().getId();
        User user = userRepository.findById(userId).orElseThrow();
        return ResponseEntity.ok(oneAlertService.updatePreferences(user, request));
    }

    @GetMapping("/consent")
    public ResponseEntity<?> getMyConsent() {
        Long userId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(userId).orElse(null);
        if (student == null) {
            return ResponseEntity.ok(Map.of(
                "applicable", false,
                "message", "Consent settings apply to student accounts."
            ));
        }
        return ResponseEntity.ok(oneAlertService.getOrCreateConsent(student));
    }

    @PutMapping("/consent")
    public ResponseEntity<?> updateMyConsent(@RequestBody ConsentUpdateRequest request) {
        Long userId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(userId).orElse(null);
        if (student == null) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "message", "Consent settings can only be updated by authenticated students."
            ));
        }
        return ResponseEntity.ok(oneAlertService.updateConsent(student, request));
    }
}
