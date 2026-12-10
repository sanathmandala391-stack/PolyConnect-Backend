package com.polyconnect.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "circular_intelligence_logs")
public class CircularIntelligenceLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "circular_uid", nullable = false, unique = true, length = 180)
    private String circularUid;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(name = "circular_type", length = 80)
    private String circularType;

    @Column(name = "notification_date", length = 60)
    private String notificationDate;

    @Column(name = "pdf_url", length = 600)
    private String pdfUrl;

    @Column(name = "is_timetable", nullable = false)
    private boolean timetable = false;

    @Column(name = "is_fee_deadline", nullable = false)
    private boolean feeDeadline = false;

    @Column(name = "extracted_deadline", length = 40)
    private String extractedDeadline;

    @Column(name = "ai_summary", nullable = false, columnDefinition = "TEXT")
    private String aiSummary;

    @Column(name = "email_broadcast_count", nullable = false)
    private int emailBroadcastCount = 0;

    @Column(name = "processed_at", nullable = false)
    private LocalDateTime processedAt = LocalDateTime.now(ZoneOffset.UTC);

    public CircularIntelligenceLog() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getCircularUid() { return circularUid; }
    public void setCircularUid(String circularUid) { this.circularUid = circularUid; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getCircularType() { return circularType; }
    public void setCircularType(String circularType) { this.circularType = circularType; }

    public String getNotificationDate() { return notificationDate; }
    public void setNotificationDate(String notificationDate) { this.notificationDate = notificationDate; }

    public String getPdfUrl() { return pdfUrl; }
    public void setPdfUrl(String pdfUrl) { this.pdfUrl = pdfUrl; }

    public boolean isTimetable() { return timetable; }
    public void setTimetable(boolean timetable) { this.timetable = timetable; }

    public boolean isFeeDeadline() { return feeDeadline; }
    public void setFeeDeadline(boolean feeDeadline) { this.feeDeadline = feeDeadline; }

    public String getExtractedDeadline() { return extractedDeadline; }
    public void setExtractedDeadline(String extractedDeadline) { this.extractedDeadline = extractedDeadline; }

    public String getAiSummary() { return aiSummary; }
    public void setAiSummary(String aiSummary) { this.aiSummary = aiSummary; }

    public int getEmailBroadcastCount() { return emailBroadcastCount; }
    public void setEmailBroadcastCount(int emailBroadcastCount) { this.emailBroadcastCount = emailBroadcastCount; }

    public LocalDateTime getProcessedAt() { return processedAt; }
    public void setProcessedAt(LocalDateTime processedAt) { this.processedAt = processedAt; }
}
