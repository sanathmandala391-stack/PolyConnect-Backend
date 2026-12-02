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

    public Map<String, Object> getMyNotifications() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        List<Notification> notifs = notificationService.getUserNotifications(student.getId(), 0, 5);
        long unread = notificationService.getUnreadCount(student.getId());

        Map<String, Object> res = new HashMap<>();
        res.put("unreadCount", unread);
        res.put("recentNotifications", notifs.stream().map(n -> Map.of(
            "title", n.getTitle() != null ? n.getTitle() : "",
            "message", n.getMessage() != null ? n.getMessage() : "",
            "type", n.getType() != null ? n.getType() : "GENERAL",
            "isRead", Boolean.TRUE.equals(n.getRead()),
            "date", n.getCreatedAt() != null ? n.getCreatedAt().toString() : ""
        )).toList());

        return res;
    }

    /**
     * Searches official SBTET circulars using both Title/Subject and NotificationDate/CircularNo field schemas.
     */
    public Map<String, Object> searchSbtetCirculars(String query) {
        JsonNode circulars = circularService.getActiveCirculars();
        List<Map<String, Object>> matches = new ArrayList<>();

        if (circulars != null && circulars.isArray()) {
            String q = (query != null) ? query.toLowerCase().trim() : "";
            for (JsonNode c : circulars) {
                String title = firstNonBlank(c, "Title", "Subject", "title", "subject");
                String circularType = firstNonBlank(c, "CircularType", "CircularNo", "circularType");
                String date = firstNonBlank(c, "NotificationDate", "CircularDate", "date");
                String fileUrl = firstNonBlank(c, "Url", "FileName", "link");

                if (q.isBlank() || title.toLowerCase().contains(q) || circularType.toLowerCase().contains(q)) {
                    matches.add(Map.of(
                        "title", title,
                        "type", circularType,
                        "date", date,
                        "fileUrl", fileUrl
                    ));
                    if (matches.size() >= 6) break;
                }
            }
        }

        Map<String, Object> res = new HashMap<>();
        res.put("query", query != null && !query.isBlank() ? query : "Latest");
        res.put("resultsCount", matches.size());
        res.put("circulars", matches);
        return res;
    }

    private String firstNonBlank(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.hasNonNull(key)) {
                String val = node.get(key).asText("");
                if (!val.isBlank()) return val;
            }
        }
        return "";
    }
}
