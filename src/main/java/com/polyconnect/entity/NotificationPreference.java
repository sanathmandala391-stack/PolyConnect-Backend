package com.polyconnect.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "notification_preferences")
public class NotificationPreference {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    @JsonIgnore
    private User user;

    @Column(name = "user_id", insertable = false, updatable = false)
    private Long userId;

    @Column(name = "in_app_enabled", nullable = false)
    private boolean inAppEnabled = true;

    @Column(name = "email_enabled", nullable = false)
    private boolean emailEnabled = true;

    @Column(name = "daily_digest_enabled", nullable = false)
    private boolean dailyDigestEnabled = true;

    @Column(name = "exam_alerts_enabled", nullable = false)
    private boolean examAlertsEnabled = true;

    @Column(name = "circular_alerts_enabled", nullable = false)
    private boolean circularAlertsEnabled = true;

    @Column(name = "attendance_alerts_enabled", nullable = false)
    private boolean attendanceAlertsEnabled = true;

    @Column(name = "result_alerts_enabled", nullable = false)
    private boolean resultAlertsEnabled = true;

    @Column(name = "scholarship_alerts_enabled", nullable = false)
    private boolean scholarshipAlertsEnabled = true;

    @Column(name = "career_alerts_enabled", nullable = false)
    private boolean careerAlertsEnabled = true;

    @Column(name = "disabled_categories", columnDefinition = "TEXT")
    private String disabledCategories;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now(ZoneOffset.UTC);

    @PrePersist
    @PreUpdate
    public void touch() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public boolean isCategoryEnabled(OneAlertCategory category) {
        if (category == null) return true;
        return switch (category) {
            case EXAM -> examAlertsEnabled;
            case CIRCULAR -> circularAlertsEnabled;
            case ATTENDANCE -> attendanceAlertsEnabled;
            case RESULT, HALL_TICKET -> resultAlertsEnabled;
            case SCHOLARSHIP -> scholarshipAlertsEnabled;
            case CAREER -> careerAlertsEnabled;
            case ACADEMIC, COLLEGE, SYSTEM -> true;
        };
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public User getUser() { return user; }
    public void setUser(User user) {
        this.user = user;
        this.userId = user != null ? user.getId() : null;
    }

    public Long getUserId() { return userId; }

    public boolean isInAppEnabled() { return inAppEnabled; }
    public void setInAppEnabled(boolean inAppEnabled) { this.inAppEnabled = inAppEnabled; }

    public boolean isEmailEnabled() { return emailEnabled; }
    public void setEmailEnabled(boolean emailEnabled) { this.emailEnabled = emailEnabled; }

    public boolean isDailyDigestEnabled() { return dailyDigestEnabled; }
    public void setDailyDigestEnabled(boolean dailyDigestEnabled) { this.dailyDigestEnabled = dailyDigestEnabled; }

    public boolean isExamAlertsEnabled() { return examAlertsEnabled; }
    public void setExamAlertsEnabled(boolean examAlertsEnabled) { this.examAlertsEnabled = examAlertsEnabled; }

    public boolean isCircularAlertsEnabled() { return circularAlertsEnabled; }
    public void setCircularAlertsEnabled(boolean circularAlertsEnabled) { this.circularAlertsEnabled = circularAlertsEnabled; }

    public boolean isAttendanceAlertsEnabled() { return attendanceAlertsEnabled; }
    public void setAttendanceAlertsEnabled(boolean attendanceAlertsEnabled) { this.attendanceAlertsEnabled = attendanceAlertsEnabled; }

    public boolean isResultAlertsEnabled() { return resultAlertsEnabled; }
    public void setResultAlertsEnabled(boolean resultAlertsEnabled) { this.resultAlertsEnabled = resultAlertsEnabled; }

    public boolean isScholarshipAlertsEnabled() { return scholarshipAlertsEnabled; }
    public void setScholarshipAlertsEnabled(boolean scholarshipAlertsEnabled) { this.scholarshipAlertsEnabled = scholarshipAlertsEnabled; }

    public boolean isCareerAlertsEnabled() { return careerAlertsEnabled; }
    public void setCareerAlertsEnabled(boolean careerAlertsEnabled) { this.careerAlertsEnabled = careerAlertsEnabled; }

    public String getDisabledCategories() { return disabledCategories; }
    public void setDisabledCategories(String disabledCategories) { this.disabledCategories = disabledCategories; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
