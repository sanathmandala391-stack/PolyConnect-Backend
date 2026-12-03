package com.polyconnect.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Notification;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.NotificationService;
import com.polyconnect.service.SbtetCircularService;
import org.springframework.stereotype.Component;

import java.util.*;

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
        List<Notification> notifs = notificationService.getUserNotifications(student.getId(), 0, 10);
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
     * Searches all official SBTET circulars using tokenized keyword matching
     * across title, circular number/type, description, and date.
     */
    public Map<String, Object> searchSbtetCirculars(String query) {
        JsonNode circulars = circularService.getActiveCirculars();
        List<Map<String, Object>> allRows = new ArrayList<>();

        String[] tokens = query != null
            ? query.toLowerCase().trim().split("[^a-z0-9]+")
            : new String[0];
        List<String> keywords = Arrays.stream(tokens)
            .filter(t -> t.length() >= 3)
            .toList();

        record ScoredCircular(Map<String, Object> row, int score, int index) {}
        List<ScoredCircular> scored = new ArrayList<>();

        if (circulars != null && circulars.isArray()) {
            int idx = 0;
            for (JsonNode c : circulars) {
                String title = firstNonBlank(c, "Title", "Subject", "title", "subject");
                String circularType = firstNonBlank(c, "CircularType", "CircularNo", "circularType");
                String date = firstNonBlank(c, "NotificationDate", "CircularDate", "date", "timeStamp");
                String fileUrl = firstNonBlank(c, "Url", "FileName", "link");
                String desc = firstNonBlank(c, "Description", "Remarks", "description");

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", title);
                item.put("type", circularType);
                item.put("date", date);
                if (!desc.isBlank()) item.put("description", desc);
                item.put("fileUrl", fileUrl);
                allRows.add(item);

                String searchable = (title + " " + circularType + " " + desc + " " + date).toLowerCase();
                int score = 0;
                for (String kw : keywords) {
                    if (title.toLowerCase().contains(kw)) score += 5;
                    else if (searchable.contains(kw)) score += 2;
                }
                if (keywords.isEmpty() || score > 0) {
                    scored.add(new ScoredCircular(item, score, idx));
                }
                idx++;
            }
        }

        scored.sort((a, b) -> {
            int cmp = Integer.compare(b.score(), a.score());
            return cmp != 0 ? cmp : Integer.compare(a.index(), b.index());
        });

        List<Map<String, Object>> matches = scored.stream()
            .limit(10)
            .map(ScoredCircular::row)
            .toList();

        if (matches.isEmpty() && !allRows.isEmpty()) {
            matches = allRows.stream().limit(8).toList();
        }

        Map<String, Object> res = new HashMap<>();
        res.put("query", query != null && !query.isBlank() ? query : "Latest");
        res.put("totalActiveCirculars", allRows.size());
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
