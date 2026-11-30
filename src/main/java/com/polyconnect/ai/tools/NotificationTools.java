package com.polyconnect.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Notification;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.NotificationService;
import com.polyconnect.service.SbtetCircularService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class NotificationTools {

    private final NotificationService notificationService;
    private final SbtetCircularService circularService;
    private final StudentRepository studentRepository;

    public NotificationTools(
        NotificationService notificationService,
        SbtetCircularService circularService,
        StudentRepository studentRepository
    ) {
        this.notificationService = notificationService;
        this.circularService = circularService;
        this.studentRepository = studentRepository;
    }

    /**
     * Retrieves the student's personal notifications and unread alert count.
     */
    public Map<String, Object> getMyNotifications() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        List<Notification> notifs = notificationService.getUserNotifications(student.getId());
        long unread = notificationService.getUnreadCount(student.getId());

        Map<String, Object> res = new HashMap<>();
        res.put("unreadCount", unread);
        res.put("totalNotifications", notifs.size());
        res.put("recentNotifications", notifs.stream().limit(5).map(n -> Map.of(
            "title", n.getTitle() != null ? n.getTitle() : "",
            "message", n.getMessage() != null ? n.getMessage() : "",
            "type", n.getType() != null ? n.getType() : "GENERAL",
            "isRead", Boolean.TRUE.equals(n.getRead()),
            "date", n.getCreatedAt() != null ? n.getCreatedAt().toString() : ""
        )).toList());

        return res;
    }

    /**
     * Searches official State Board of Technical Education and Training (SBTET) circulars.
     */
    public Map<String, Object> searchSbtetCirculars(String query) {
        JsonNode circulars = circularService.getActiveCirculars();
        List<Map<String, Object>> matches = new ArrayList<>();

        if (circulars != null && circulars.isArray()) {
            String q = (query != null) ? query.toLowerCase().trim() : "";
            for (JsonNode c : circulars) {
                String subject = c.path("Subject").asText("");
                String circularNo = c.path("CircularNo").asText("");
                String date = c.path("CircularDate").asText("");
                String fileUrl = c.path("FileName").asText("");

                if (q.isBlank() || subject.toLowerCase().contains(q) || circularNo.toLowerCase().contains(q)) {
                    matches.add(Map.of(
                        "subject", subject,
                        "circularNo", circularNo,
                        "date", date,
                        "fileUrl", fileUrl
                    ));
                    if (matches.size() >= 5) break;
                }
            }
        }

        Map<String, Object> res = new HashMap<>();
        res.put("query", query != null ? query : "All recent");
        res.put("resultsCount", matches.size());
        res.put("circulars", matches);
        return res;
    }
}
