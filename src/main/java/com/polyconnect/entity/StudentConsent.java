package com.polyconnect.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "student_consents")
public class StudentConsent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false, unique = true)
    @JsonIgnore
    private Student student;

    @Column(name = "student_id", insertable = false, updatable = false)
    private Long studentId;

    @Column(name = "guardian_name", length = 150)
    private String guardianName;

    @Column(name = "guardian_email", length = 150)
    private String guardianEmail;

    @Column(name = "guardian_attendance_consent", nullable = false)
    private boolean guardianAttendanceConsent = false;

    @Column(name = "email_alerts_consent", nullable = false)
    private boolean emailAlertsConsent = true;

    @Column(name = "digest_consent", nullable = false)
    private boolean digestConsent = true;

    @Column(name = "consented_at")
    private LocalDateTime consentedAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now(ZoneOffset.UTC);

    @PrePersist
    @PreUpdate
    public void touch() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Student getStudent() { return student; }
    public void setStudent(Student student) {
        this.student = student;
        this.studentId = student != null ? student.getId() : null;
    }

    public Long getStudentId() { return studentId; }

    public String getGuardianName() { return guardianName; }
    public void setGuardianName(String guardianName) { this.guardianName = guardianName; }

    public String getGuardianEmail() { return guardianEmail; }
    public void setGuardianEmail(String guardianEmail) { this.guardianEmail = guardianEmail; }

    public boolean isGuardianAttendanceConsent() { return guardianAttendanceConsent; }
    public void setGuardianAttendanceConsent(boolean guardianAttendanceConsent) { this.guardianAttendanceConsent = guardianAttendanceConsent; }

    public boolean isEmailAlertsConsent() { return emailAlertsConsent; }
    public void setEmailAlertsConsent(boolean emailAlertsConsent) { this.emailAlertsConsent = emailAlertsConsent; }

    public boolean isDigestConsent() { return digestConsent; }
    public void setDigestConsent(boolean digestConsent) { this.digestConsent = digestConsent; }

    public LocalDateTime getConsentedAt() { return consentedAt; }
    public void setConsentedAt(LocalDateTime consentedAt) { this.consentedAt = consentedAt; }

    public LocalDateTime getRevokedAt() { return revokedAt; }
    public void setRevokedAt(LocalDateTime revokedAt) { this.revokedAt = revokedAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
