package com.polyconnect.entity;

/**
 * Lifecycle stages for student certificate and bonafide applications routed to a department HOD.
 */
public enum CertificateStatus {
    SUBMITTED,
    UNDER_REVIEW,
    APPROVED,
    READY_FOR_COLLECTION,
    COLLECTED,
    REJECTED
}
