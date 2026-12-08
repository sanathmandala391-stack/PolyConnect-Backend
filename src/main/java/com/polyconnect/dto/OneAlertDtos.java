package com.polyconnect.dto;

import com.polyconnect.entity.InformationVerificationStatus;
import com.polyconnect.entity.NotificationPriority;
import com.polyconnect.entity.OneAlertCategory;

import java.time.LocalDateTime;

public final class OneAlertDtos {

    private OneAlertDtos() {}

    public record TargetCriteria(
        String collegeCode,
        String branchCode,
        String semester,
        String schemeCode,
        String targetRole
    ) {
        public String toSummary() {
            return String.format(
                "college=%s branch=%s sem=%s scheme=%s role=%s",
                blankToAll(collegeCode),
                blankToAll(branchCode),
                blankToAll(semester),
                blankToAll(schemeCode),
                blankToAll(targetRole)
            );
        }

        private static String blankToAll(String s) {
            return (s == null || s.isBlank()) ? "ALL" : s.trim().toUpperCase();
        }
    }

    public record OneAlertRequest(
        String title,
        String message,
        OneAlertCategory category,
        NotificationPriority priority,
        InformationVerificationStatus verificationStatus,
        String actionUrl,
        String sourceUrl,
        String relatedModule,
        Long relatedEntityId,
        String dedupKey,
        boolean sendEmail,
        LocalDateTime scheduledAt
    ) {}

    public record OneAlertDispatchSummary(
        int matchedRecipients,
        int inAppDelivered,
        int emailQueued,
        int deduplicatedSkipped,
        int preferenceSkipped
    ) {}

    public record PreferenceUpdateRequest(
        Boolean inAppEnabled,
        Boolean emailEnabled,
        Boolean dailyDigestEnabled,
        Boolean examAlertsEnabled,
        Boolean circularAlertsEnabled,
        Boolean attendanceAlertsEnabled,
        Boolean resultAlertsEnabled,
        Boolean scholarshipAlertsEnabled,
        Boolean careerAlertsEnabled
    ) {}

    public record ConsentUpdateRequest(
        String guardianName,
        String guardianEmail,
        Boolean guardianAttendanceConsent,
        Boolean emailAlertsConsent,
        Boolean digestConsent
    ) {}

    public record AdminBroadcastRequest(
        String title,
        String message,
        OneAlertCategory category,
        NotificationPriority priority,
        InformationVerificationStatus verificationStatus,
        String actionUrl,
        String sourceUrl,
        String collegeCode,
        String branchCode,
        String semester,
        String schemeCode,
        String targetRole,
        String dedupKey,
        Boolean sendEmail
    ) {}
}
