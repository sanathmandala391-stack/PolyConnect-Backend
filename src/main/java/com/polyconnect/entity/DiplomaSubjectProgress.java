package com.polyconnect.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "diploma_subject_progress")
public class DiplomaSubjectProgress {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(nullable = false, length = 20)
    private String pin;

    @Column(name = "scheme_code", length = 20)
    private String schemeCode;

    @Column(name = "sem_id", nullable = false)
    private Integer semId;

    @Column(name = "semester_label", nullable = false, length = 20)
    private String semesterLabel;

    @Column(name = "subject_code", nullable = false, length = 40)
    private String subjectCode;

    @Column(name = "subject_name", nullable = false, length = 200)
    private String subjectName;

    @Column(name = "subject_order", nullable = false)
    private Integer subjectOrder = 0;

    @Column(name = "latest_status", nullable = false, length = 30)
    private String latestStatus; // PASSED, BACKLOG, NOT_ATTEMPTED

    @Column(name = "attempt_count", nullable = false)
    private Integer attemptCount = 1;

    @Column(name = "had_backlog", nullable = false)
    private boolean hadBacklog = false;

    @Column(name = "cleared_backlog", nullable = false)
    private boolean clearedBacklog = false;

    @Column(name = "cleared_exam_month_year", length = 60)
    private String clearedExamMonthYear;

    @Column(name = "mid1_marks", length = 20)
    private String mid1Marks;

    @Column(name = "mid2_marks", length = 20)
    private String mid2Marks;

    @Column(name = "internal_marks", length = 20)
    private String internalMarks;

    @Column(name = "end_exam_marks", length = 20)
    private String endExamMarks;

    @Column(name = "subject_total", length = 20)
    private String subjectTotal;

    @Column(name = "hybrid_grade", length = 20)
    private String hybridGrade;

    @Column(name = "grade_point", nullable = false)
    private Integer gradePoint = 0;

    @Column(name = "max_credits", nullable = false)
    private Double maxCredits = 0.0;

    @Column(name = "credits_gained", nullable = false)
    private Double creditsGained = 0.0;

    @Column(name = "latest_exam_month_year", length = 60)
    private String latestExamMonthYear;

    @Column(name = "whole_or_supply", length = 10)
    private String wholeOrSupply;

    @Column(name = "attempts_history_json", columnDefinition = "TEXT")
    private String attemptsHistoryJson;

    @Column(name = "synced_at", nullable = false)
    private LocalDateTime syncedAt = LocalDateTime.now(ZoneOffset.UTC);

    public DiplomaSubjectProgress() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getStudentId() { return studentId; }
    public void setStudentId(Long studentId) { this.studentId = studentId; }

    public String getPin() { return pin; }
    public void setPin(String pin) { this.pin = pin; }

    public String getSchemeCode() { return schemeCode; }
    public void setSchemeCode(String schemeCode) { this.schemeCode = schemeCode; }

    public Integer getSemId() { return semId; }
    public void setSemId(Integer semId) { this.semId = semId; }

    public String getSemesterLabel() { return semesterLabel; }
    public void setSemesterLabel(String semesterLabel) { this.semesterLabel = semesterLabel; }

    public String getSubjectCode() { return subjectCode; }
    public void setSubjectCode(String subjectCode) { this.subjectCode = subjectCode; }

    public String getSubjectName() { return subjectName; }
    public void setSubjectName(String subjectName) { this.subjectName = subjectName; }

    public Integer getSubjectOrder() { return subjectOrder; }
    public void setSubjectOrder(Integer subjectOrder) { this.subjectOrder = subjectOrder; }

    public String getLatestStatus() { return latestStatus; }
    public void setLatestStatus(String latestStatus) { this.latestStatus = latestStatus; }

    public Integer getAttemptCount() { return attemptCount; }
    public void setAttemptCount(Integer attemptCount) { this.attemptCount = attemptCount; }

    public boolean isHadBacklog() { return hadBacklog; }
    public void setHadBacklog(boolean hadBacklog) { this.hadBacklog = hadBacklog; }

    public boolean isClearedBacklog() { return clearedBacklog; }
    public void setClearedBacklog(boolean clearedBacklog) { this.clearedBacklog = clearedBacklog; }

    public String getClearedExamMonthYear() { return clearedExamMonthYear; }
    public void setClearedExamMonthYear(String clearedExamMonthYear) { this.clearedExamMonthYear = clearedExamMonthYear; }

    public String getMid1Marks() { return mid1Marks; }
    public void setMid1Marks(String mid1Marks) { this.mid1Marks = mid1Marks; }

    public String getMid2Marks() { return mid2Marks; }
    public void setMid2Marks(String mid2Marks) { this.mid2Marks = mid2Marks; }

    public String getInternalMarks() { return internalMarks; }
    public void setInternalMarks(String internalMarks) { this.internalMarks = internalMarks; }

    public String getEndExamMarks() { return endExamMarks; }
    public void setEndExamMarks(String endExamMarks) { this.endExamMarks = endExamMarks; }

    public String getSubjectTotal() { return subjectTotal; }
    public void setSubjectTotal(String subjectTotal) { this.subjectTotal = subjectTotal; }

    public String getHybridGrade() { return hybridGrade; }
    public void setHybridGrade(String hybridGrade) { this.hybridGrade = hybridGrade; }

    public Integer getGradePoint() { return gradePoint; }
    public void setGradePoint(Integer gradePoint) { this.gradePoint = gradePoint; }

    public Double getMaxCredits() { return maxCredits; }
    public void setMaxCredits(Double maxCredits) { this.maxCredits = maxCredits; }

    public Double getCreditsGained() { return creditsGained; }
    public void setCreditsGained(Double creditsGained) { this.creditsGained = creditsGained; }

    public String getLatestExamMonthYear() { return latestExamMonthYear; }
    public void setLatestExamMonthYear(String latestExamMonthYear) { this.latestExamMonthYear = latestExamMonthYear; }

    public String getWholeOrSupply() { return wholeOrSupply; }
    public void setWholeOrSupply(String wholeOrSupply) { this.wholeOrSupply = wholeOrSupply; }

    public String getAttemptsHistoryJson() { return attemptsHistoryJson; }
    public void setAttemptsHistoryJson(String attemptsHistoryJson) { this.attemptsHistoryJson = attemptsHistoryJson; }

    public LocalDateTime getSyncedAt() { return syncedAt; }
    public void setSyncedAt(LocalDateTime syncedAt) { this.syncedAt = syncedAt; }
}
