package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.dto.OneAlertDtos.OneAlertDispatchSummary;
import com.polyconnect.dto.OneAlertDtos.OneAlertRequest;
import com.polyconnect.dto.OneAlertDtos.TargetCriteria;
import com.polyconnect.entity.*;
import com.polyconnect.integration.ai.AiDoubtSolverClient;
import com.polyconnect.repository.CircularIntelligenceLogRepository;
import com.polyconnect.repository.StudentReminderRepository;
import com.polyconnect.repository.StudentRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Automated TG SBTET Circular Intelligence:
 * Monitors active circulars, downloads and parses official PDFs, summarizes via Gemini AI,
 * detects Timetable & Examination Fee deadlines, and dispatches OneAlert + Email notifications.
 */
@Service
public class CircularIntelligenceService {

    private static final Logger log = LoggerFactory.getLogger(CircularIntelligenceService.class);
    private static final int MAX_PDF_BYTES = 4 * 1024 * 1024;
    private static final int TOP_SCAN_WINDOW = 25;
    private static final int CONSECUTIVE_EXISTING_STOP_THRESHOLD = 3;
    private static final int RECENT_BROADCAST_DAYS = 10;
    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final Pattern TIMETABLE_PATTERN = Pattern.compile(
            "\\b(time\\s*table|timetable|exam\\s*schedule|practical\\s*schedule|schedule\\s*of\\s*exam)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DEADLINE_PATTERN = Pattern.compile(
            "\\b(exam\\s*fee|fee\\s*payment|last\\s*date|deadline|due\\s*date|condonation|hall\\s*ticket|application)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DATE_PATTERN = Pattern.compile(
            "\\b(\\d{2}[-./]\\d{2}[-./]\\d{4}|\\d{4}-\\d{2}-\\d{2})\\b"
    );

    private final SbtetCircularService sbtetCircularService;
    private final CircularIntelligenceLogRepository logRepository;
    private final AiDoubtSolverClient aiClient;
    private final OneAlertService oneAlertService;
    private final StudentRepository studentRepository;
    private final StudentReminderRepository reminderRepository;
    private final RestClient downloadClient;

    public CircularIntelligenceService(
            SbtetCircularService sbtetCircularService,
            CircularIntelligenceLogRepository logRepository,
            AiDoubtSolverClient aiClient,
            OneAlertService oneAlertService,
            StudentRepository studentRepository,
            StudentReminderRepository reminderRepository
    ) {
        this.sbtetCircularService = sbtetCircularService;
        this.logRepository = logRepository;
        this.aiClient = aiClient;
        this.oneAlertService = oneAlertService;
        this.studentRepository = studentRepository;
        this.reminderRepository = reminderRepository;

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(8000);
        rf.setReadTimeout(15000);
        this.downloadClient = RestClient.builder()
                .requestFactory(rf)
                .defaultHeader("User-Agent", "PolyConnect-SBTET-CircularMonitor/1.0")
                .build();
    }

    public List<CircularIntelligenceLog> getRecentIntelligence(int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 100);
        List<CircularIntelligenceLog> existing = logRepository.findAllByOrderByProcessedAtDesc(PageRequest.of(0, safeLimit));
        if (existing.isEmpty()) {
            scanAndSummarizeNewCirculars(false);
            existing = logRepository.findAllByOrderByProcessedAtDesc(PageRequest.of(0, safeLimit));
        }
        return existing;
    }

    @Scheduled(fixedDelay = 1800000L, initialDelay = 75000L)
    public void scheduledCircularScan() {
        try {
            scanAndSummarizeNewCirculars(true);
        } catch (Exception ex) {
            log.warn("Scheduled circular scan skipped cleanly: {}", ex.getMessage());
        }
    }

    /**
     * Scans active SBTET circulars, summarizes unseen PDFs outside DB transactions,
     * broadcasts new notifications via OneAlert + Email, and registers deadline reminders.
     */
    public Map<String, Object> scanAndSummarizeNewCirculars(boolean broadcastEmailForNew) {
        int processed = 0;
        int emailedCount = 0;
        int remindersCreated = 0;

        JsonNode tableNode;
        try {
            tableNode = sbtetCircularService.getActiveCirculars();
        } catch (Exception ex) {
            log.warn("Could not fetch SBTET circulars feed: {}", ex.getMessage());
            return Map.of("processed", 0, "emailed", 0, "error", ex.getMessage());
        }

        if (tableNode == null || !tableNode.isArray()) {
            return Map.of("processed", 0, "emailed", 0);
        }

        boolean hadExistingLogs = logRepository.count() > 0;
        int maxPerRun = hadExistingLogs ? 6 : 10;
        int consecutiveExisting = 0;
        int scannedIndex = 0;
        LocalDate todayIst = LocalDate.now(IST_ZONE);

        for (JsonNode item : tableNode) {
            if (processed >= maxPerRun) break;
            if (hadExistingLogs && scannedIndex >= TOP_SCAN_WINDOW) break;
            scannedIndex++;

            String title = text(item, "Title");
            if (title.isBlank()) continue;

            String type = text(item, "CircularType");
            String notifDate = text(item, "NotificationDate");
            String rawUrl = text(item, "Url");
            String resolvedUrl = normalizeSbtetUrl(rawUrl);
            String rawId = text(item, "ID");
            String uid = buildUid(rawId, title, resolvedUrl);

            if (logRepository.existsByCircularUid(uid)) {
                consecutiveExisting++;
                // Feed is newest-first; once we hit existing history at the top, stop walking into older PDFs.
                if (hadExistingLogs && consecutiveExisting >= CONSECUTIVE_EXISTING_STOP_THRESHOLD) {
                    break;
                }
                continue;
            }
            consecutiveExisting = 0;

            // 1. Download PDF & extract text outside DB transactions
            String pdfText = "";
            if (resolvedUrl != null && !resolvedUrl.isBlank()) {
                pdfText = extractPdfTextSafely(resolvedUrl);
            }

            String combined = title + "\n" + pdfText;
            boolean isTimetable = TIMETABLE_PATTERN.matcher(combined).find();
            boolean isFeeDeadline = DEADLINE_PATTERN.matcher(combined).find();
            String extractedDeadline = extractDeadlineDate(combined);

            // 2. Summarize via Gemini AI (or clean deterministic fallback)
            String summary = aiClient.summarizeCircular(title, type, pdfText);

            CircularIntelligenceLog entry = new CircularIntelligenceLog();
            entry.setCircularUid(uid);
            entry.setTitle(truncate(title, 500));
            entry.setCircularType(truncate(type, 80));
            entry.setNotificationDate(truncate(notifDate, 60));
            entry.setPdfUrl(truncate(resolvedUrl, 600));
            entry.setTimetable(isTimetable);
            entry.setFeeDeadline(isFeeDeadline);
            entry.setExtractedDeadline(extractedDeadline);
            entry.setAiSummary(summary);
            entry.setProcessedAt(LocalDateTime.now(ZoneOffset.UTC));

            // 3. Broadcast automatically ONLY for genuinely new and recent circulars after baseline is established
            boolean recentEnough = isRecentForBroadcast(notifDate, todayIst);
            boolean shouldBroadcast = broadcastEmailForNew && hadExistingLogs && recentEnough;
            if (shouldBroadcast) {
                try {
                    OneAlertCategory alertCat = isTimetable
                            ? OneAlertCategory.EXAM
                            : OneAlertCategory.CIRCULAR;
                    NotificationPriority prio = (isTimetable || isFeeDeadline)
                            ? NotificationPriority.HIGH
                            : NotificationPriority.NORMAL;

                    StringBuilder msg = new StringBuilder();
                    msg.append(summary);
                    if (extractedDeadline != null) {
                        msg.append("\n\nImportant Date / Deadline Detected: ").append(extractedDeadline);
                    }
                    if (resolvedUrl != null && !resolvedUrl.isBlank()) {
                        msg.append("\nOfficial Circular PDF: ").append(resolvedUrl);
                    }

                    OneAlertDispatchSummary dispatch = oneAlertService.dispatchTargeted(
                            new TargetCriteria(null, null, null, null, "STUDENT"),
                            new OneAlertRequest(
                                    truncate((isTimetable ? "[Timetable] " : "[SBTET Circular] ") + title, 195),
                                    msg.toString(),
                                    alertCat,
                                    prio,
                                    InformationVerificationStatus.PUBLISHED,
                                    "/circulars",
                                    resolvedUrl,
                                    "CIRCULAR_INTELLIGENCE",
                                    null,
                                    "CIRCULAR_AI_" + uid,
                                    true,
                                    null
                            )
                    );
                    entry.setEmailBroadcastCount(dispatch.emailQueued());
                    emailedCount += dispatch.emailQueued();

                    // 4. Auto-create deadline reminder for students when Timetable or Exam Fee deadline detected
                    if (isTimetable || isFeeDeadline) {
                        remindersCreated += createAutoDeadlineReminders(title, isTimetable, extractedDeadline);
                    }
                } catch (Exception ex) {
                    log.warn("OneAlert dispatch failed for circular {}: {}", uid, ex.getMessage());
                }
            }

            logRepository.save(entry);
            processed++;
        }

        return Map.of(
                "processed", processed,
                "emailed", emailedCount,
                "remindersCreated", remindersCreated
        );
    }

    private int createAutoDeadlineReminders(String title, boolean isTimetable, String dueDate) {
        List<Student> students = studentRepository.findByStatus(UserStatus.APPROVED);
        String prefix = isTimetable ? "[Timetable Alert] " : "[Fee/App Deadline] ";
        String reminderTitle = truncate(prefix + title, 180);
        String category = isTimetable ? "EXAM" : "FEE";
        int created = 0;

        for (Student s : students) {
            try {
                List<StudentReminder> existing = reminderRepository
                        .findByStudentIdOrderByCompletedAscDueDateAscCreatedAtDesc(s.getId());
                boolean alreadyExists = existing.stream()
                        .anyMatch(r -> reminderTitle.equalsIgnoreCase(r.getTitle()));
                if (alreadyExists) continue;

                StudentReminder r = new StudentReminder();
                r.setStudentId(s.getId());
                r.setTitle(reminderTitle);
                r.setCategory(category);
                r.setDueDate(dueDate);
                r.setPriority("HIGH");
                r.setNotes("Auto-generated from official SBTET Circular Intelligence.");
                reminderRepository.save(r);
                created++;
            } catch (Exception ex) {
                log.debug("Skipped auto-reminder for student {}: {}", s.getId(), ex.getMessage());
            }
        }
        return created;
    }

    String extractPdfTextSafely(String pdfUrl) {
        try {
            if (!isAllowedCircularHost(pdfUrl)) {
                return "";
            }
            byte[] bytes = downloadClient.get()
                    .uri(pdfUrl)
                    .retrieve()
                    .body(byte[].class);

            if (bytes == null || bytes.length == 0 || bytes.length > MAX_PDF_BYTES) {
                return "";
            }
            // Verify PDF header %PDF-
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F') {
                return "";
            }

            try (PDDocument doc = Loader.loadPDF(bytes)) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(1);
                stripper.setEndPage(Math.min(5, doc.getNumberOfPages()));
                return stripper.getText(doc);
            }
        } catch (Exception ex) {
            log.debug("Could not extract PDF text from {}: {}", pdfUrl, ex.getMessage());
            return "";
        }
    }

    static String extractDeadlineDate(String text) {
        if (text == null || text.isBlank()) return null;
        Matcher m = DATE_PATTERN.matcher(text);
        if (m.find()) {
            String raw = m.group(1);
            if (raw.matches("\\d{4}-\\d{2}-\\d{2}")) return raw;
            String[] parts = raw.split("[-./]");
            if (parts.length == 3) {
                return parts[2] + "-" + parts[1] + "-" + parts[0];
            }
            return raw;
        }
        return null;
    }

    static boolean isRecentForBroadcast(String notifDate, LocalDate referenceDate) {
        if (notifDate == null || notifDate.isBlank()) {
            return true;
        }
        LocalDate parsed = parseNotificationDate(notifDate);
        if (parsed == null) {
            return true;
        }
        return !parsed.isBefore(referenceDate.minusDays(RECENT_BROADCAST_DAYS));
    }

    static LocalDate parseNotificationDate(String rawDate) {
        if (rawDate == null || rawDate.isBlank()) return null;
        String trimmed = rawDate.trim();
        if (trimmed.length() >= 10 && trimmed.charAt(4) == '-' && trimmed.charAt(7) == '-') {
            try {
                return LocalDate.parse(trimmed.substring(0, 10), DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (Exception ignored) {
                // Fall through to alternative formats
            }
        }
        for (String pattern : List.of("dd-MM-yyyy", "dd/MM/yyyy", "dd.MM.yyyy")) {
            try {
                String candidate = trimmed.length() >= 10 ? trimmed.substring(0, 10) : trimmed;
                return LocalDate.parse(candidate, DateTimeFormatter.ofPattern(pattern));
            } catch (Exception ignored) {
                // Try next format
            }
        }
        return null;
    }

    private static boolean isAllowedCircularHost(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return (lower.startsWith("https://") || lower.startsWith("http://"))
                && lower.contains("sbtet.telangana.gov.in");
    }

    private static String normalizeSbtetUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return "";
        String trimmed = rawUrl.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed.replace(" ", "%20");
        }
        String path = trimmed.startsWith("/") ? trimmed.substring(1) : trimmed;
        return ("https://www.sbtet.telangana.gov.in/" + path).replace(" ", "%20");
    }

    private static String buildUid(String id, String title, String url) {
        String source = (id != null && !id.isBlank() ? id : "") + "|" + title + "|" + url;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (Exception e) {
            return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8)).toString();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode val = node.path(field);
        return (val.isMissingNode() || val.isNull()) ? "" : val.asText("").trim();
    }

    private static String truncate(String val, int max) {
        if (val == null) return "";
        return val.length() <= max ? val : val.substring(0, max);
    }
}
