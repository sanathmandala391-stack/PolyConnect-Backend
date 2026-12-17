-- V13__sbtet_resilient_snapshots.sql
-- Stores persistent last-known-good JSON snapshots of live SBTET API responses
-- so PolyConnect continues serving real synced data smoothly whenever SBTET is down.

CREATE TABLE IF NOT EXISTS sbtet_api_snapshots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    endpoint_key VARCHAR(80) NOT NULL,
    request_key VARCHAR(180) NOT NULL,
    payload_json LONGTEXT NOT NULL,
    fetched_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_sbtet_snapshot_endpoint_request UNIQUE (endpoint_key, request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_sbtet_snapshot_updated ON sbtet_api_snapshots (endpoint_key, updated_at);
