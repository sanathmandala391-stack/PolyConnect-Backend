package com.polyconnect.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // EAGER, not LAZY: User is a JOINED-inheritance base class (Student/Hod extend it), and
    // Hibernate cannot safely build a lazy proxy for a polymorphic JOINED base type without
    // bytecode enhancement.
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "user_id", nullable = false)
    @JsonIgnore
    private User user;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(nullable = false, length = 50)
    private String type; // Legacy action/type string preserved for compatibility

    @Column(name = "is_read")
    private Boolean read = false;

    @Column(name = "action_url")
    private String actionUrl;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(nullable = false, length = 20)
    private String priority = "NORMAL"; // LOW, NORMAL, HIGH, CRITICAL

    @Column(nullable = false, length = 40)
    private String category = "ACADEMIC"; // EXAM, RESULT, HALL_TICKET, CIRCULAR, ATTENDANCE, SCHOLARSHIP, CAREER, ACADEMIC, COLLEGE, SYSTEM

    @Column(name = "source_url", length = 500)
    private String sourceUrl;

    @Column(name = "verification_status", nullable = false, length = 30)
    private String verificationStatus = "VERIFIED";

    @Column(name = "delivery_status", nullable = false, length = 30)
    private String deliveryStatus = "DELIVERED";

    @Column(name = "targeting_criteria", length = 500)
    private String targetingCriteria;

    @Column(name = "related_module", length = 64)
    private String relatedModule;

    @Column(name = "related_entity_id")
    private Long relatedEntityId;

    @Column(name = "scheduled_at")
    private LocalDateTime scheduledAt;

    @Column(name = "dedup_key", length = 160)
    private String dedupKey;

    public Notification() {}

    public Notification(User user, String title, String message, String type, String actionUrl) {
        this.user = user;
        this.title = title;
        this.message = message;
        this.type = type;
        this.actionUrl = actionUrl;
        this.read = false;
        this.category = inferCategoryFromLegacyType(type);
    }

    private static String inferCategoryFromLegacyType(String legacyType) {
        if (legacyType == null) return "ACADEMIC";
        String u = legacyType.toUpperCase();
        if (u.contains("ATTENDANCE")) return "ATTENDANCE";
        if (u.contains("RESULT")) return "RESULT";
        if (u.contains("HALL")) return "HALL_TICKET";
        if (u.contains("CIRCULAR")) return "CIRCULAR";
        if (u.contains("EXAM")) return "EXAM";
        if (u.contains("SCHOLARSHIP")) return "SCHOLARSHIP";
        if (u.contains("CAREER")) return "CAREER";
        if (u.contains("APPROVAL") || u.contains("CERTIFICATE")) return "COLLEGE";
        return "ACADEMIC";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public Boolean getRead() { return read; }
    public void setRead(Boolean read) { this.read = read; }
    public Boolean isRead() { return Boolean.TRUE.equals(read); }

    public String getActionUrl() { return actionUrl; }
    public void setActionUrl(String actionUrl) { this.actionUrl = actionUrl; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }

    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }

    public String getDeliveryStatus() { return deliveryStatus; }
    public void setDeliveryStatus(String deliveryStatus) { this.deliveryStatus = deliveryStatus; }

    public String getTargetingCriteria() { return targetingCriteria; }
    public void setTargetingCriteria(String targetingCriteria) { this.targetingCriteria = targetingCriteria; }

    public String getRelatedModule() { return relatedModule; }
    public void setRelatedModule(String relatedModule) { this.relatedModule = relatedModule; }

    public Long getRelatedEntityId() { return relatedEntityId; }
    public void setRelatedEntityId(Long relatedEntityId) { this.relatedEntityId = relatedEntityId; }

    public LocalDateTime getScheduledAt() { return scheduledAt; }
    public void setScheduledAt(LocalDateTime scheduledAt) { this.scheduledAt = scheduledAt; }

    public String getDedupKey() { return dedupKey; }
    public void setDedupKey(String dedupKey) { this.dedupKey = dedupKey; }
}
