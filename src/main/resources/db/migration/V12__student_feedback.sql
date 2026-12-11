-- V12__student_feedback.sql
-- Stores portal feedback submissions directly in the database (no email dispatch).

CREATE TABLE IF NOT EXISTS student_feedback (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    email VARCHAR(180) NOT NULL,
    mobile_number VARCHAR(30) NOT NULL,
    message TEXT NOT NULL,
    submitted_by_user_id BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_student_feedback_created_at ON student_feedback (created_at);
