package com.polyconnect.service;

import com.polyconnect.dto.OneAlertDtos.*;
import com.polyconnect.entity.*;
import com.polyconnect.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * POLYCONNECT OneAlert — Centralized multi-channel notification & outbox engine.
 * Used across modules for deduplicated in-app alerts + non-blocking async Gmail SMTP emails
 * respecting user preferences and explicit student consents.
 */
@Service
public class OneAlertService {

    private static final Logger log = LoggerFactory.getLogger(OneAlertService.class);

    private final NotificationRepository notificationRepository;
    private final NotificationPreferenceRepository preferenceRepository;
    private final StudentConsentRepository consentRepository;
    private final NotificationOutboxRepository outboxRepository;
    private final NotificationTargetingService targetingService;
    private final NotificationService notificationService;
    private final EmailService emailService;
    private final EmailTemplateService emailTemplateService;
    private final AuditLogService auditLogService;

    public OneAlertService(
        NotificationRepository notificationRepository,
        NotificationPreferenceRepository preferenceRepository,
        StudentConsentRepository consentRepository,
        NotificationOutboxRepository outboxRepository,
        NotificationTargetingService targetingService,
        NotificationService notificationService,
        EmailService emailService,
        EmailTemplateService emailTemplateService,
        AuditLogService auditLogService
    ) {
        this.notificationRepository = notificationRepository;
        this.preferenceRepository = preferenceRepository;
        this.consentRepository = consentRepository;
        this.outboxRepository = outboxRepository;
        this.targetingService = targetingService;
        this.notificationService = notificationService;
        this.emailService = emailService;
        this.emailTemplateService = emailTemplateService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public NotificationPreference getOrCreatePreferences(User user) {
        return preferenceRepository.findByUserId(user.getId()).orElseGet(() -> {
            NotificationPreference pref = new NotificationPreference();
            pref.setUser(user);
            return preferenceRepository.save(pref);
        });
    }

    @Transactional
    public NotificationPreference updatePreferences(User user, PreferenceUpdateRequest req) {
        NotificationPreference pref = getOrCreatePreferences(user);
        if (req.inAppEnabled() != null) pref.setInAppEnabled(req.inAppEnabled());
        if (req.emailEnabled() != null) pref.setEmailEnabled(req.emailEnabled());
        if (req.dailyDigestEnabled() != null) pref.setDailyDigestEnabled(req.dailyDigestEnabled());
        if (req.examAlertsEnabled() != null) pref.setExamAlertsEnabled(req.examAlertsEnabled());
        if (req.circularAlertsEnabled() != null) pref.setCircularAlertsEnabled(req.circularAlertsEnabled());
        if (req.attendanceAlertsEnabled() != null) pref.setAttendanceAlertsEnabled(req.attendanceAlertsEnabled());
        if (req.resultAlertsEnabled() != null) pref.setResultAlertsEnabled(req.resultAlertsEnabled());
        if (req.scholarshipAlertsEnabled() != null) pref.setScholarshipAlertsEnabled(req.scholarshipAlertsEnabled());
        if (req.careerAlertsEnabled() != null) pref.setCareerAlertsEnabled(req.careerAlertsEnabled());
        return preferenceRepository.save(pref);
    }

    @Transactional
    public StudentConsent getOrCreateConsent(Student student) {
        return consentRepository.findByStudentId(student.getId()).orElseGet(() -> {
            StudentConsent sc = new StudentConsent();
            sc.setStudent(student);
            return consentRepository.save(sc);
        });
    }

    @Transactional
    public StudentConsent updateConsent(Student student, ConsentUpdateRequest req) {
        StudentConsent sc = getOrCreateConsent(student);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (req.guardianName() != null) sc.setGuardianName(req.guardianName().trim());
        if (req.guardianEmail() != null) sc.setGuardianEmail(req.guardianEmail().trim());
        if (req.emailAlertsConsent() != null) sc.setEmailAlertsConsent(req.emailAlertsConsent());
        if (req.digestConsent() != null) sc.setDigestConsent(req.digestConsent());
        if (req.guardianAttendanceConsent() != null) {
            boolean prev = sc.isGuardianAttendanceConsent();
            boolean next = req.guardianAttendanceConsent();
            sc.setGuardianAttendanceConsent(next);
            if (next && !prev) {
                sc.setConsentedAt(now);
                sc.setRevokedAt(null);
            } else if (!next && prev) {
                sc.setRevokedAt(now);
            }
        }
        StudentConsent saved = consentRepository.save(sc);
        auditLogService.record(
            "CONSENT_UPDATED",
            "ONEALERT",
            "STUDENT_CONSENT",
            String.valueOf(student.getId()),
            "guardianAttendanceConsent=" + saved.isGuardianAttendanceConsent()
                + ", emailAlertsConsent=" + saved.isEmailAlertsConsent()
        );
        return saved;
    }

    @Transactional
    public OneAlertDispatchSummary dispatchTargeted(TargetCriteria criteria, OneAlertRequest request) {
        List<User> recipients = targetingService.resolveTargetUsers(criteria);
        int inApp = 0;
        int email = 0;
        int deduped = 0;
        int prefSkipped = 0;

        String criteriaSummary = criteria != null ? criteria.toSummary() : "ALL";
        for (User recipient : recipients) {
            UserDispatchOutcome outcome = dispatchSingleInternal(recipient, request, criteriaSummary);
            if (outcome.deduplicated()) deduped++;
            if (outcome.preferenceSkipped()) prefSkipped++;
            if (outcome.inAppSent()) inApp++;
            if (outcome.emailQueued()) email++;
        }

        auditLogService.record(
            "ONEALERT_TARGETED_DISPATCH",
            "ONEALERT",
            request.relatedModule() != null ? request.relatedModule() : "SYSTEM",
            request.relatedEntityId() != null ? String.valueOf(request.relatedEntityId()) : null,
            String.format(
                "title=%s criteria=[%s] matched=%d inApp=%d email=%d dedup=%d prefSkip=%d",
                request.title(), criteriaSummary, recipients.size(), inApp, email, deduped, prefSkipped
            )
        );

        return new OneAlertDispatchSummary(recipients.size(), inApp, email, deduped, prefSkipped);
    }

    @Transactional
    public UserDispatchOutcome dispatchToUser(User recipient, OneAlertRequest request) {
        return dispatchSingleInternal(recipient, request, "DIRECT_USER");
    }

    private UserDispatchOutcome dispatchSingleInternal(User recipient, OneAlertRequest req, String criteriaSummary) {
        OneAlertCategory cat = req.category() != null ? req.category() : OneAlertCategory.ACADEMIC;
        NotificationPriority prio = req.priority() != null ? req.priority() : NotificationPriority.NORMAL;
        InformationVerificationStatus verStatus = req.verificationStatus() != null
            ? req.verificationStatus()
            : InformationVerificationStatus.VERIFIED;

        String effectiveDedup = (req.dedupKey() != null && !req.dedupKey().isBlank())
            ? req.dedupKey().trim()
            : null;

        if (effectiveDedup != null && notificationRepository.existsByUserIdAndDedupKey(recipient.getId(), effectiveDedup)) {
            return new UserDispatchOutcome(false, false, true, false);
        }

        NotificationPreference pref = getOrCreatePreferences(recipient);
        boolean criticalBypass = (prio == NotificationPriority.CRITICAL);
        if (!criticalBypass && !pref.isCategoryEnabled(cat)) {
            return new UserDispatchOutcome(false, false, false, true);
        }

        boolean inAppDelivered = false;
        Notification savedNotification = null;
        if (criticalBypass || pref.isInAppEnabled()) {
            Notification n = new Notification();
            n.setUser(recipient);
            n.setTitle(req.title());
            n.setMessage(req.message());
            n.setType(cat.name() + "_ALERT");
            n.setCategory(cat.name());
            n.setPriority(prio.name());
            n.setVerificationStatus(verStatus.name());
            n.setActionUrl(req.actionUrl());
            n.setSourceUrl(req.sourceUrl());
            n.setTargetingCriteria(criteriaSummary);
            n.setRelatedModule(req.relatedModule());
            n.setRelatedEntityId(req.relatedEntityId());
            n.setScheduledAt(req.scheduledAt());
            n.setDedupKey(effectiveDedup);
            n.setDeliveryStatus("DELIVERED");
            savedNotification = notificationService.dispatchPreparedNotification(n);
            inAppDelivered = true;

            recordOutbox(
                recipient.getId(),
                savedNotification.getId(),
                "IN_APP",
                recipient.getUsername(),
                req.title(),
                cat.name(),
                prio.name(),
                effectiveDedup,
                "SENT",
                null
            );
        }

        boolean emailQueued = false;
        boolean emailConsented = !(recipient instanceof Student s)
            || getOrCreateConsent(s).isEmailAlertsConsent();

        if (req.sendEmail() && (criticalBypass || (pref.isEmailEnabled() && emailConsented))
            && recipient.getEmail() != null && recipient.getEmail().contains("@")) {
            if (effectiveDedup == null
                || !outboxRepository.existsByUserIdAndChannelAndDedupKey(recipient.getId(), "EMAIL", effectiveDedup)) {
                String html = emailTemplateService.renderGeneralNotificationHtml(req.title(), req.message());
                boolean queued = emailService.sendEmail(
                    recipient.getEmail(),
                    "[POLYCONNECT OneAlert] " + req.title(),
                    req.message(),
                    html,
                    cat.name() + "_ALERT"
                );
                recordOutbox(
                    recipient.getId(),
                    savedNotification != null ? savedNotification.getId() : null,
                    "EMAIL",
                    EmailOutboxService.maskEmail(recipient.getEmail()),
                    req.title(),
                    cat.name(),
                    prio.name(),
                    effectiveDedup,
                    queued ? "SENT" : "FAILED",
                    queued ? null : "Gmail SMTP unavailable or unconfigured"
                );
                emailQueued = queued;
            }
        }

        return new UserDispatchOutcome(inAppDelivered, emailQueued, false, false);
    }

    private void recordOutbox(
        Long userId,
        Long notificationId,
        String channel,
        String recipientMasked,
        String title,
        String category,
        String priority,
        String dedupKey,
        String status,
        String error
    ) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        NotificationOutbox row = new NotificationOutbox();
        row.setUserId(userId);
        row.setNotificationId(notificationId);
        row.setChannel(channel);
        row.setRecipientMasked(recipientMasked);
        row.setTitle(title != null && title.length() > 255 ? title.substring(0, 255) : title);
        row.setCategory(category);
        row.setPriority(priority);
        row.setDedupKey(dedupKey);
        row.setStatus(status);
        row.setAttemptCount(1);
        row.setNextRetryAt(now);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setLastError(error);
        if ("SENT".equals(status)) {
            row.setDeliveredAt(now);
        }
        outboxRepository.save(row);
    }

    public record UserDispatchOutcome(
        boolean inAppSent,
        boolean emailQueued,
        boolean deduplicated,
        boolean preferenceSkipped
    ) {}
}
