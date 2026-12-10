-- V11__diploma_progress_tracker.sql
-- Stores per-student normalized subject progress and full examination attempt history
-- synchronized automatically with SBTET Consolidated & Semester Results.

CREATE TABLE IF NOT EXISTS diploma_subject_progress (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    pin VARCHAR(20) NOT NULL,
    scheme_code VARCHAR(20) NULL,
    sem_id INT NOT NULL,
    semester_label VARCHAR(20) NOT NULL,
    subject_code VARCHAR(40) NOT NULL,
    subject_name VARCHAR(200) NOT NULL,
    subject_order INT NOT NULL DEFAULT 0,
    latest_status VARCHAR(30) NOT NULL, -- PASSED, BACKLOG, NOT_ATTEMPTED
    attempt_count INT NOT NULL DEFAULT 1,
    had_backlog BOOLEAN NOT NULL DEFAULT FALSE,
    cleared_backlog BOOLEAN NOT NULL DEFAULT FALSE,
    cleared_exam_month_year VARCHAR(60) NULL,
    mid1_marks VARCHAR(20) NULL,
    mid2_marks VARCHAR(20) NULL,
    internal_marks VARCHAR(20) NULL,
    end_exam_marks VARCHAR(20) NULL,
    subject_total VARCHAR(20) NULL,
    hybrid_grade VARCHAR(20) NULL,
    grade_point INT NOT NULL DEFAULT 0,
    max_credits DOUBLE NOT NULL DEFAULT 0,
    credits_gained DOUBLE NOT NULL DEFAULT 0,
    latest_exam_month_year VARCHAR(60) NULL,
    whole_or_supply VARCHAR(10) NULL,
    attempts_history_json TEXT NULL,
    synced_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_dsp_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    CONSTRAINT uq_dsp_student_sem_subj UNIQUE (student_id, sem_id, subject_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_dsp_student_status ON diploma_subject_progress (student_id, latest_status);
