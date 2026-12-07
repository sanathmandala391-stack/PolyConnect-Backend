package com.polyconnect.controller;

import com.polyconnect.entity.ChatMessage;
import com.polyconnect.entity.ChatRoom;
import com.polyconnect.entity.SeniorProfile;
import com.polyconnect.entity.User;
import com.polyconnect.repository.ChatRoomRepository;
import com.polyconnect.repository.UserRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.EmailService;
import com.polyconnect.service.EmailTemplateService;
import com.polyconnect.service.NotificationService;
import com.polyconnect.service.SeniorConnectService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/seniors")
public class SeniorConnectController {

    private final SeniorConnectService seniorConnectService;
    private final UserRepository userRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final EmailService emailService;
    private final EmailTemplateService emailTemplateService;
    private final NotificationService notificationService;

    @Autowired
    public SeniorConnectController(
        SeniorConnectService seniorConnectService,
        UserRepository userRepository,
        ChatRoomRepository chatRoomRepository,
        EmailService emailService,
        EmailTemplateService emailTemplateService,
        NotificationService notificationService
    ) {
        this.seniorConnectService = seniorConnectService;
        this.userRepository = userRepository;
        this.chatRoomRepository = chatRoomRepository;
        this.emailService = emailService;
        this.emailTemplateService = emailTemplateService;
        this.notificationService = notificationService;
    }

    public SeniorConnectController(
        SeniorConnectService seniorConnectService,
        UserRepository userRepository,
        ChatRoomRepository chatRoomRepository,
        EmailService emailService,
        NotificationService notificationService
    ) {
        this(
            seniorConnectService,
            userRepository,
            chatRoomRepository,
            emailService,
            new EmailTemplateService(),
            notificationService
        );
    }

    @GetMapping("/mentors")
    public ResponseEntity<List<SeniorProfile>> getMentors() {
        Long currentUserId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(seniorConnectService.getAvailableMentors(currentUserId));
    }

    @GetMapping("/profile/{userId}")
    public ResponseEntity<SeniorProfile> getProfile(@PathVariable Long userId) {
        return ResponseEntity.ok(seniorConnectService.getSeniorProfile(userId));
    }

    @PostMapping("/profile")
    public ResponseEntity<SeniorProfile> saveProfile(@RequestBody SeniorProfile profile) {
        User user = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        return ResponseEntity.ok(seniorConnectService.saveSeniorProfile(profile, user));
    }

    @PostMapping("/chat/start")
    public ResponseEntity<?> startChat(@RequestBody Map<String, Object> body) {
        Long mentorId = Long.valueOf(body.get("mentorId").toString());
        String topic = (String) body.get("topic");

        User student = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        User mentor = userRepository.findById(mentorId).orElseThrow();

        try {
            return ResponseEntity.ok(seniorConnectService.getOrCreateChatRoom(mentor, student, topic));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "message", ex.getMessage()
            ));
        }
    }

    @GetMapping("/chat/rooms")
    public ResponseEntity<List<ChatRoom>> getMyChatRooms() {
        Long userId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(seniorConnectService.getUserChatRooms(userId));
    }

    @GetMapping("/chat/rooms/{roomId}/messages")
    public ResponseEntity<List<ChatMessage>> getRoomMessages(@PathVariable Long roomId) {
        Long currentUserId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(seniorConnectService.getMessagesAndMarkRead(roomId, currentUserId));
    }

    @PostMapping("/chat/rooms/{roomId}/read")
    public ResponseEntity<Map<String, Object>> markRoomMessagesRead(@PathVariable Long roomId) {
        Long currentUserId = TenantContext.getCurrentUser().getId();
        seniorConnectService.getMessagesAndMarkRead(roomId, currentUserId);
        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        return ResponseEntity.ok(res);
    }

    @PostMapping("/chat/rooms/{roomId}/messages")
    public ResponseEntity<ChatMessage> sendMessage(
        @PathVariable Long roomId,
        @RequestBody Map<String, String> body
    ) {
        User sender = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        return ResponseEntity.ok(seniorConnectService.sendMessage(roomId, sender, body.get("content")));
    }

    @PostMapping("/chat/rooms/{roomId}/notify-offline")
    public ResponseEntity<Map<String, Object>> notifyOfflineRoomMentor(
        @PathVariable Long roomId,
        @RequestBody Map<String, String> body
    ) {
        User sender = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        ChatRoom room = chatRoomRepository.findById(roomId).orElseThrow();
        User recipientUser = (room.getMentor() != null && room.getMentor().getId().equals(sender.getId()))
                ? room.getStudent()
                : room.getMentor();

        String recipientName = recipientUser != null ? recipientUser.getFullName() : "Participant";
        String subject = body.getOrDefault("subject", "PolyConnect: You have a session to solve the Doubts");
        String message = body.getOrDefault("message",
            "Respected " + recipientName + ",\n\n" +
            sender.getFullName() + " has sent a mentorship doubt message on PolyConnect.\n" +
            "Topic: " + (room.getTopic() != null ? room.getTopic() : "Academic Mentorship") + "\n\n" +
            "Please log in to PolyConnect at your earliest convenience to reply.\n\n" +
            "Regards,\nPolyConnect Mentorship Cell\nState Board of Technical Education & Training (SBTET)"
        );

        String recipientEmail = recipientUser != null ? recipientUser.getEmail() : null;
        if (recipientEmail == null || recipientEmail.isBlank()) {
            String fallbackBodyEmail = body.get("recipientEmail");
            if (fallbackBodyEmail != null && !fallbackBodyEmail.isBlank()) {
                recipientEmail = fallbackBodyEmail.trim();
            }
        }

        return dispatchMentorAlertAndRespond(recipientUser, recipientEmail, subject, message,
                sender.getFullName() + " sent a mentorship alert in Room #" + roomId,
                "/student/seniors/chat/" + roomId);
    }

    @PostMapping("/mentors/{mentorId}/notify-offline")
    public ResponseEntity<Map<String, Object>> notifyOfflineMentorDirect(
        @PathVariable Long mentorId,
        @RequestBody Map<String, String> body
    ) {
        User student = userRepository.findById(TenantContext.getCurrentUser().getId()).orElseThrow();
        User mentor = userRepository.findById(mentorId).orElseThrow();

        String subject = body.getOrDefault("subject", "PolyConnect: You have a session to solve the Doubts (Academic Mentorship)");
        String message = body.getOrDefault("message",
            "Respected " + mentor.getFullName() + ",\n\n" +
            "Student " + student.getFullName() + " has requested a mentorship session on PolyConnect Senior Connect.\n\n" +
            "Please log in to PolyConnect to connect with the student.\n\n" +
            "Regards,\nPolyConnect Mentorship Cell\nState Board of Technical Education & Training (SBTET)"
        );

        String recipientEmail = mentor.getEmail();
        if (recipientEmail == null || recipientEmail.isBlank()) {
            String fallbackBodyEmail = body.get("recipientEmail");
            if (fallbackBodyEmail != null && !fallbackBodyEmail.isBlank()) {
                recipientEmail = fallbackBodyEmail.trim();
            }
        }

        return dispatchMentorAlertAndRespond(mentor, recipientEmail, subject, message,
                "Student " + student.getFullName() + " requested a doubt solving session on PolyConnect",
                "/student/seniors");
    }

    private ResponseEntity<Map<String, Object>> dispatchMentorAlertAndRespond(
        User recipientUser,
        String recipientEmail,
        String subject,
        String textBody,
        String inAppSummary,
        String actionUrl
    ) {
        boolean emailConfigured = emailService.isEmailConfigured();
        boolean emailSent = false;
        if (recipientEmail != null && !recipientEmail.isBlank() && recipientEmail.contains("@")) {
            String html = buildGovAlertHtml(subject, textBody);
            emailSent = emailService.sendEmail(recipientEmail, subject, textBody, html, "SENIOR_MENTOR_ALERT");
        }

        boolean notificationSaved = false;
        if (recipientUser != null) {
            try {
                notificationService.sendNotification(
                    recipientUser,
                    subject,
                    inAppSummary,
                    "MENTOR_SESSION_REQUEST",
                    actionUrl
                );
                notificationSaved = true;
            } catch (Exception ignored) {}
        }

        String notice = "";
        if (!emailSent) {
            if (!emailConfigured) {
                notice = "In-app portal alert saved, but email could not be sent because MAIL_USERNAME and MAIL_PASSWORD are not configured in backend .env.";
            } else if (recipientEmail == null || recipientEmail.isBlank() || !recipientEmail.contains("@")) {
                notice = "In-app portal alert saved, but recipient does not have a valid registered email address.";
            } else {
                notice = "In-app portal alert saved, but Gmail SMTP delivery failed to enqueue. Check backend logs.";
            }
        }

        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("emailSent", emailSent);
        res.put("emailConfigured", emailConfigured);
        res.put("notificationSaved", notificationSaved);
        res.put("recipient", recipientEmail != null ? recipientEmail : "");
        res.put("notice", notice);
        return ResponseEntity.ok(res);
    }

    private String buildGovAlertHtml(String subject, String textBody) {
        return emailTemplateService.renderGeneralNotificationHtml(subject, textBody);
    }
}