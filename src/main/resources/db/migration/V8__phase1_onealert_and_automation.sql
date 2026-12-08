-- V8__phase1_onealert_and_automation.sql
-- Phase 1A: POLYCONNECT OneAlert centralized notification engine, preferences/consent,
-- delivery tracking, automation job telemetry, and immutable audit trail.

ALTER TABLE notifications
    ADD COLUMN priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN category VARCHAR(40) NOT NULL DEFAULT 'ACADEMIC',
    ADD COLUMN source_url VARCHAR(500) NULL,
    ADD COLUMN verification_status VARCHAR(30) NOT NULL DEFAULT 'VERIFIED',
    ADD COLUMN delivery_status VARCHAR(30) NOT NULL DEFAULT 'DELIVERED',
    ADD COLUMN targeting_criteria VARCHAR(500) NULL,
    ADD COLUMN related_module VARCHAR(64) NULL,
    ADD COLUMN related_entity_id BIGINT NULL,
    ADD COLUMN scheduled_at DATETIME NULL,
    ADD COLUMN dedup_key VARCHAR(160) NULL;

CREATE UNIQUE INDEX uq_notif_user_dedup ON notifications (user_id, dedup_key);
CREATE INDEX idx_notif_user_category ON notifications (user_id, category);
CREATE INDEX idx_notif_user_priority ON notifications (user_id, priority);

CREATE TABLE IF NOT EXISTS notification_preferences (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE,
    in_app_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    email_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    daily_digest_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    exam_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    circular_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    attendance_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    result_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    scholarship_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    career_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    disabled_categories TEXT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_np_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS student_consents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL UNIQUE,
    guardian_name VARCHAR(150) NULL,
    guardian_email VARCHAR(150) NULL,
    guardian_attendance_consent BOOLEAN NOT NULL DEFAULT FALSE,
    email_alerts_consent BOOLEAN NOT NULL DEFAULT TRUE,
    digest_consent BOOLEAN NOT NULL DEFAULT TRUE,
    consented_at DATETIME NULL,
    revoked_at DATETIME NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sc_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS notification_outbox (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    notification_id BIGINT NULL,
    email_outbox_id BIGINT NULL,
    channel VARCHAR(20) NOT NULL,
    recipient_masked VARCHAR(180) NULL,
    title VARCHAR(255) NOT NULL,
    category VARCHAR(40) NOT NULL,
    priority VARCHAR(20) NOT NULL,
    dedup_key VARCHAR(160) NULL,
    status VARCHAR(30) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_retry_at DATETIME NOT NULL,
    last_error VARCHAR(1000) NULL,
    created_at DATETIME NOT NULL,
    delivered_at DATETIME NULL,
    updated_at DATETIME NOT NULL,
    INDEX idx_no_status_retry (status, next_retry_at),
    INDEX idx_no_user (user_id, created_at),
    CONSTRAINT fk_no_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS automation_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_code VARCHAR(80) NOT NULL UNIQUE,
    job_name VARCHAR(160) NOT NULL,
    cron_expression VARCHAR(80) NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    status VARCHAR(30) NOT NULL DEFAULT 'IDLE',
    last_run_at DATETIME NULL,
    last_success_at DATETIME NULL,
    next_run_at DATETIME NULL,
    last_duration_ms BIGINT NULL,
    items_processed INT NOT NULL DEFAULT 0,
    last_error VARCHAR(1000) NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS automation_execution_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    job_code VARCHAR(80) NOT NULL,
    status VARCHAR(30) NOT NULL,
    started_at DATETIME NOT NULL,
    finished_at DATETIME NULL,
    duration_ms BIGINT NULL,
    items_processed INT NOT NULL DEFAULT 0,
    summary VARCHAR(1000) NULL,
    error_message VARCHAR(1000) NULL,
    triggered_by VARCHAR(100) NOT NULL DEFAULT 'SCHEDULER',
    INDEX idx_ael_job_started (job_code, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT NULL,
    actor_username VARCHAR(120) NOT NULL,
    actor_role VARCHAR(40) NOT NULL,
    action VARCHAR(100) NOT NULL,
    module VARCHAR(64) NOT NULL,
    entity_type VARCHAR(64) NULL,
    entity_id VARCHAR(80) NULL,
    details TEXT NULL,
    created_at DATETIME NOT NULL,
    INDEX idx_audit_module_created (module, created_at),
    INDEX idx_audit_actor (actor_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO automation_jobs (job_code, job_name, cron_expression, enabled, status) VALUES
('ATTENDANCE_SYNC', 'SBTET Biometric Attendance Sync', '0 0 2 * * ?', TRUE, 'IDLE'),
('RESULT_WATCHER', 'SBTET Result Release Watcher', '0 0 */2 * * *', TRUE, 'IDLE'),
('EMAIL_OUTBOX_WORKER', 'Persistent Gmail SMTP Outbox Worker', 'fixedDelay=15000', TRUE, 'IDLE'),
('ONEALERT_DELIVERY', 'POLYCONNECT OneAlert Delivery Engine', 'event-driven', TRUE, 'IDLE');
