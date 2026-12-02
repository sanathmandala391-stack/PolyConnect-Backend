-- V6__result_release_notifications.sql
-- Tracks released/notified SBTET exam result snapshots per student PIN to prevent duplicates
-- and detect new semester results or revaluation/supply mark updates.

CREATE TABLE IF NOT EXISTS result_notifications_sent (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_pin VARCHAR(30) NOT NULL,
    result_key VARCHAR(120) NOT NULL,
    snapshot_hash VARCHAR(64) NOT NULL,
    exam_month_year VARCHAR(60) NULL,
    semester VARCHAR(20) NULL,
    sgpa VARCHAR(20) NULL,
    cgpa VARCHAR(20) NULL,
    notified_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uq_pin_result_key (student_pin, result_key),
    INDEX idx_res_notif_pin (student_pin)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
