package com.polyconnect.ai.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.polyconnect.entity.Student;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_action_audit")
public class AiActionAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    @JsonIgnore
    private Student student;

    @Column(name = "action_type", nullable = false, length = 50)
    private String actionType; // e.g. "COMPLAINT_CREATED", "HOD_REQUEST_SUBMITTED"

    @Column(name = "action_status", nullable = false, length = 30)
    private String actionStatus; // "SUCCESS", "REJECTED", "CONFIRMATION_REQUIRED"

    @Column(columnDefinition = "TEXT")
    private String details;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public AiActionAudit() {}

    public AiActionAudit(Student student, String actionType, String actionStatus, String details) {
        this.student = student;
        this.actionType = actionType;
        this.actionStatus = actionStatus;
        this.details = details;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Student getStudent() { return student; }
    public void setStudent(Student student) { this.student = student; }

    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }

    public String getActionStatus() { return actionStatus; }
    public void setActionStatus(String actionStatus) { this.actionStatus = actionStatus; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
