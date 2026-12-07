CREATE TABLE IF NOT EXISTS email_outbox (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    recipient VARCHAR(255) NOT NULL,
    subject VARCHAR(500) NOT NULL,
    text_content MEDIUMTEXT,
    html_content MEDIUMTEXT,
    email_type VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 5,
    next_retry_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    sent_at DATETIME NULL,
    last_error VARCHAR(1000) NULL,
    provider_message_id VARCHAR(128) NULL,
    INDEX idx_email_outbox_status_retry (status, next_retry_at),
    INDEX idx_email_outbox_created_at (created_at)
);

