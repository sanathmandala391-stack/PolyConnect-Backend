package com.polyconnect.dto;

/**
 * Structured internal outcome of a single Gmail SMTP send attempt.
 */
public record SmtpDeliveryResult(
    boolean accepted,
    String messageId,
    long latencyMs,
    boolean retryable,
    String errorCategory,
    String safeErrorMessage
) {
    public static SmtpDeliveryResult accepted(String messageId, long latencyMs) {
        return new SmtpDeliveryResult(true, messageId, latencyMs, false, null, null);
    }

    public static SmtpDeliveryResult failed(
        long latencyMs,
        boolean retryable,
        String errorCategory,
        String safeErrorMessage
    ) {
        return new SmtpDeliveryResult(false, null, latencyMs, retryable, errorCategory, safeErrorMessage);
    }
}
