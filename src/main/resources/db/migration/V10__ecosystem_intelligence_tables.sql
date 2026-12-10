-- V10__ecosystem_intelligence_tables.sql
-- Adds tables for Student Reminders, Student Complaints/Grievances, Circular Intelligence AI Logs,
-- Final-Year Career Hub Opportunities, and Diploma Syllabus Progress Tracker.

CREATE TABLE IF NOT EXISTS student_reminders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    title VARCHAR(180) NOT NULL,
    category VARCHAR(40) NOT NULL DEFAULT 'EXAM',
    due_date VARCHAR(20) NULL,
    priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    notes VARCHAR(500) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sr_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_sr_student_completed ON student_reminders (student_id, completed);

CREATE TABLE IF NOT EXISTS student_complaints (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_number VARCHAR(40) NOT NULL UNIQUE,
    student_id BIGINT NOT NULL,
    college_id BIGINT NULL,
    branch_id BIGINT NULL,
    assigned_hod_id BIGINT NULL,
    category VARCHAR(50) NOT NULL,
    subject VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'SUBMITTED',
    hod_response TEXT NULL,
    hod_email_notified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at DATETIME NULL,
    CONSTRAINT fk_cmp_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    CONSTRAINT fk_cmp_college FOREIGN KEY (college_id) REFERENCES colleges(id) ON DELETE SET NULL,
    CONSTRAINT fk_cmp_branch FOREIGN KEY (branch_id) REFERENCES branches(id) ON DELETE SET NULL,
    CONSTRAINT fk_cmp_hod FOREIGN KEY (assigned_hod_id) REFERENCES hods(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_cmp_student ON student_complaints (student_id, created_at);
CREATE INDEX idx_cmp_dept ON student_complaints (college_id, branch_id, status);

CREATE TABLE IF NOT EXISTS circular_intelligence_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    circular_uid VARCHAR(180) NOT NULL UNIQUE,
    title VARCHAR(500) NOT NULL,
    circular_type VARCHAR(80) NULL,
    notification_date VARCHAR(60) NULL,
    pdf_url VARCHAR(600) NULL,
    is_timetable BOOLEAN NOT NULL DEFAULT FALSE,
    is_fee_deadline BOOLEAN NOT NULL DEFAULT FALSE,
    extracted_deadline VARCHAR(40) NULL,
    ai_summary TEXT NOT NULL,
    email_broadcast_count INT NOT NULL DEFAULT 0,
    processed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_cil_processed ON circular_intelligence_logs (processed_at);

CREATE TABLE IF NOT EXISTS career_opportunities (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    external_id VARCHAR(180) NOT NULL UNIQUE,
    title VARCHAR(250) NOT NULL,
    organization VARCHAR(180) NOT NULL,
    opportunity_type VARCHAR(40) NOT NULL,
    branch_tags VARCHAR(200) NOT NULL DEFAULT 'ALL',
    min_semester INT NOT NULL DEFAULT 5,
    location VARCHAR(150) NOT NULL DEFAULT 'Telangana / India',
    stipend_or_salary VARCHAR(120) NULL,
    summary_matter TEXT NOT NULL,
    poster_url VARCHAR(600) NULL,
    source_name VARCHAR(120) NOT NULL,
    apply_url VARCHAR(600) NOT NULL,
    deadline_date VARCHAR(40) NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    fetched_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_co_active ON career_opportunities (active, fetched_at);

CREATE TABLE IF NOT EXISTS student_syllabus_progress (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    scheme_code VARCHAR(20) NULL,
    semester VARCHAR(20) NOT NULL,
    subject_code VARCHAR(40) NOT NULL,
    subject_name VARCHAR(180) NOT NULL,
    chapter_name VARCHAR(200) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'NOT_STARTED',
    notes VARCHAR(500) NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ssp_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_ssp_student ON student_syllabus_progress (student_id, semester);
