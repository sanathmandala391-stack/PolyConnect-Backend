package com.polyconnect.entity;

/**
 * Lifecycle states for persistent outbound email jobs in the email_outbox table.
 */
public enum EmailOutboxStatus {
    PENDING,
    PROCESSING,
    SENT,
    FAILED
}

