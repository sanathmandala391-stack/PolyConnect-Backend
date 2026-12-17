package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.polyconnect.entity.*;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Automatically checks live SBTET results for approved students, detects newly published
 * semester / supplementary / updated results without duplicate alerts, updates Student CGPA/backlogs,
 * creates portal notifications, and produces full HTML + text official SBTET Results Cards for email dispatch.
 */
@Service
public class ResultAutomationService {

    private static final Logger log = LoggerFactory.getLogger(ResultAutomationService.class);

    private final SbtetClient sbtetClient;
    private final StudentRepository studentRepository;
    private final SbtetSchemeRepository schemeRepository;
    private final SbtetSemesterRepository semesterRepository;
    private final SbtetExamMonthYearRepository examMonthYearRepository;
    private final ResultNotificationRecordRepository recordRepository;
    private final NotificationService notificationService;
    private final EmailService emailService;

    @Autowired(required = false)
    private DiplomaProgressService diplomaProgressService;

    @Autowired(required = false)
    private SbtetSnapshotService snapshotService;

    @Value("${polyconnect.portal.frontend-url:https://polyconnect-two.vercel.app}")
    private String frontendUrl;

    @Autowired
    public ResultAutomationService(
        SbtetClient sbtetClient,
        StudentRepository studentRepository,
        SbtetSchemeRepository schemeRepository,
        SbtetSemesterRepository semesterRepository,
        SbtetExamMonthYearRepository examMonthYearRepository,
        ResultNotificationRecordRepository recordRepository,
        NotificationService notificationService,
        EmailService emailService
    ) {
        this.sbtetClient = sbtetClient;
        this.studentRepository = studentRepository;
        this.schemeRepository = schemeRepository;
        this.semesterRepository = semesterRepository;
        this.examMonthYearRepository = examMonthYearRepository;
        this.recordRepository = recordRepository;
        this.notificationService = notificationService;
        this.emailService = emailService;
    }

    public record ResultEmailPayload(
        String to,
        String studentName,
        String pin,
        String examMonthYear,
        String semester,
        String subject,
        String textBody,
        String htmlBody
    ) {}

    public record ResultAutomationSummary(
        String status,
        int totalStudentsChecked,
        int newResultsDetected,
        int emailsPrepared,
        int directEmailsSent,
        List<String> newlyDiscoveredExamSessions,
        List<ResultEmailPayload> emails
    ) {}

    /**
     * Built-in Spring Boot cron job that periodically scans SBTET for newly released results
     * and directly emails official Results Cards to affected students via EmailService.
     */
    @Scheduled(cron = "${polyconnect.results.sync-cron:0 0 */2 * * *}", zone = "Asia/Kolkata")
    public void scheduledResultCheck() {
        log.info("Running scheduled SBTET new-results detection check...");
        ResultAutomationSummary summary = detectAndPrepareResultEmails(true, true);
        log.info("Scheduled result check finished: checked={}, newResults={}, directSent={}",
            summary.totalStudentsChecked(), summary.newResultsDetected(), summary.directEmailsSent());
    }

    /**
     * Checks live SBTET results for all approved students and detects new or updated releases.
     *
     * @param sendLatestOnFirstScan if true, a student with zero prior notifications receives their 1 newest result card once
     *                              while older historical semesters are silently baselined; if false, all existing results are baselined silently.
     * @param sendDirectEmails      if true and EmailService is configured, immediately sends emails from the backend too.
     */
    public ResultAutomationSummary detectAndPrepareResultEmails(boolean sendLatestOnFirstScan, boolean sendDirectEmails) {
        List<String> newSessions = syncLiveExamSessionsSafe();

        List<Student> students = studentRepository.findByStatus(UserStatus.APPROVED);
        if (students.isEmpty()) {
            return new ResultAutomationSummary("SUCCESS", 0, 0, 0, 0, newSessions, List.of());
        }

        // Load existing notified records in 1 query (prevents N+1 per student)
        Map<String, Map<String, ResultNotificationRecord>> existingByPin = recordRepository.findAll()
            .stream()
            .collect(Collectors.groupingBy(
                ResultNotificationRecord::getStudentPin,
                Collectors.toMap(
                    ResultNotificationRecord::getResultKey,
                    r -> r,
                    (a, b) -> a,
                    LinkedHashMap::new
                )
            ));

        Map<String, Integer> schemeMap = new HashMap<>();
        schemeRepository.findByActiveTrue().forEach(s -> {
            if (s.getSchemeCode() != null && s.getSbtetSchemeId() != null) {
                schemeMap.put(s.getSchemeCode().trim().toUpperCase(), s.getSbtetSchemeId());
            }
        });

        Map<String, Integer> semesterMap = new HashMap<>();
        semesterRepository.findByActiveTrueOrderBySequenceIdAsc().forEach(sem -> {
            if (sem.getSemId() != null && sem.getSequenceId() != null) {
                semesterMap.put(sem.getSemId().trim().toUpperCase(), sem.getSequenceId());
            }
        });

        List<SbtetExamMonthYear> activeSessions = examMonthYearRepository.findByActiveTrueOrderBySbtetIdDesc();
        SbtetExamMonthYear latestSession = activeSessions.isEmpty() ? null : activeSessions.get(0);

        List<ResultEmailPayload> allPayloads = new ArrayList<>();
        int totalDetected = 0;
        int directSent = 0;

        // Fetch SBTET results with bounded concurrency (4 workers) so batch checks stay fast and gentle on SBTET
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, Math.max(1, students.size())));
        List<Future<StudentCheckOutcome>> futures = new ArrayList<>();

        for (Student student : students) {
            futures.add(pool.submit(() -> checkSingleStudent(
                student,
                existingByPin.getOrDefault(student.getPin(), Collections.emptyMap()),
                schemeMap,
                semesterMap,
                latestSession,
                sendLatestOnFirstScan
            )));
        }

        try {
            for (Future<StudentCheckOutcome> future : futures) {
                try {
                    StudentCheckOutcome outcome = future.get(45, TimeUnit.SECONDS);
                    if (outcome == null) continue;

                    if (!outcome.recordsToSave().isEmpty()) {
                        recordRepository.saveAll(outcome.recordsToSave());
                    }
                    if (outcome.updatedStudent() != null) {
                        studentRepository.save(outcome.updatedStudent());
                    }
                    totalDetected += outcome.newCount();

                    for (ResultEmailPayload payload : outcome.payloads()) {
                        allPayloads.add(payload);
                        if (outcome.student() != null) {
                            safeCreatePortalNotification(outcome.student(), payload);
                        }
                        if (sendDirectEmails && emailService.isEmailConfigured()) {
                            if (emailService.sendEmail(payload.to(), payload.subject(), payload.textBody(), payload.htmlBody())) {
                                directSent++;
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Error finishing student result future: {}", e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        return new ResultAutomationSummary(
            "SUCCESS",
            students.size(),
            totalDetected,
            allPayloads.size(),
            directSent,
            newSessions,
            allPayloads
        );
    }

    private record StudentCheckOutcome(
        Student student,
        Student updatedStudent,
        int newCount,
        List<ResultNotificationRecord> recordsToSave,
        List<ResultEmailPayload> payloads
    ) {}

    @SuppressWarnings("unchecked")
    private StudentCheckOutcome checkSingleStudent(
        Student student,
        Map<String, ResultNotificationRecord> existingRecords,
        Map<String, Integer> schemeMap,
        Map<String, Integer> semesterMap,
        SbtetExamMonthYear latestSession,
        boolean sendLatestOnFirstScan
    ) {
        String pin = student.getPin();
        if (pin == null || pin.isBlank()) return null;

        boolean hadPriorHistory = !existingRecords.isEmpty();
        List<ResultNotificationRecord> recordsToSave = new ArrayList<>();
        List<ResultEmailPayload> payloads = new ArrayList<>();
        Set<String> notifiedExamSemPairs = new HashSet<>();
        int detectedCount = 0;

        Student updatedStudent = null;

        // 1. Check Consolidated Results (covers all released semesters + supply/revaluation updates)
        try {
            Map<String, Object> consolidated = sbtetClient.getConsolidatedResults(pin);
            if (consolidated != null && Boolean.TRUE.equals(consolidated.get("success"))) {
                Map<String, Object> info = castMap(consolidated.get("studentInfo"));
                Map<String, Object> cgpaInfo = castMap(consolidated.get("cgpaInfo"));
                List<Map<String, Object>> reportList = castList(consolidated.get("reportList"));
                List<Map<String, Object>> semBreakdown = castList(consolidated.get("semesterBreakdown"));

                if (!reportList.isEmpty()) {
                    if (snapshotService != null) {
                        snapshotService.saveValue(
                                SbtetResultService.SNAPSHOT_CONSOLIDATED_RESULTS,
                                SbtetSnapshotService.normalizeKeyPart(pin),
                                consolidated
                        );
                    }
                    // Sync Student CGPA & active backlogs cleanly
                    Double cgpaVal = parseDoubleObj(cgpaInfo.get("cgpa"));
                    int backlogs = countActiveBacklogs(reportList);
                    if (shouldUpdateStudentMetrics(student, cgpaVal, backlogs)) {
                        if (cgpaVal != null) {
                            student.setCgpa(BigDecimal.valueOf(cgpaVal));
                        }
                        student.setTotalBacklogs(backlogs);
                        updatedStudent = student;
                    }

                    // Sync normalized Diploma Progress Tracker & attempt history automatically
                    if (diplomaProgressService != null) {
                        try {
                            diplomaProgressService.syncFromConsolidatedPayload(student, consolidated);
                        } catch (Exception ex) {
                            log.debug("DiplomaProgressService auto-sync skipped for {}: {}", pin, ex.getMessage());
                        }
                    }

                    // Group subjects by (Semester | ExamMonthYear) preserving order
                    Map<String, String> sgpaBySem = new HashMap<>();
                    for (Map<String, Object> semRow : semBreakdown) {
                        sgpaBySem.put(str(semRow.get("semester")), str(semRow.get("sgpa")));
                    }

                    Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
                    for (Map<String, Object> sub : reportList) {
                        String sem = strOr(sub.get("semester"), "SEM");
                        String emyr = strOr(sub.get("examMonthYear"), "LATEST");
                        String groupKey = sem + "|" + emyr;
                        groups.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(sub);
                    }

                    // Determine the newest group key by highest semId/order for first-scan baseline
                    String newestGroupKey = findNewestGroupKey(groups);
                    Double cgpaParsed = parseDoubleObj(cgpaInfo.get("cgpa"));
                    String cgpaStr = cgpaParsed != null ? String.format(Locale.US, "%.2f", cgpaParsed) : "N/A";

                    for (Map.Entry<String, List<Map<String, Object>>> entry : groups.entrySet()) {
                        String groupKey = entry.getKey();
                        List<Map<String, Object>> subjects = entry.getValue();
                        String[] parts = groupKey.split("\\|", 2);
                        String sem = parts[0];
                        String emyr = parts.length > 1 ? parts[1] : "LATEST";

                        String sgpaStr = sgpaBySem.getOrDefault(sem, "N/A");
                        String resultKey = "CONSOL|" + sem.toUpperCase() + "|" + emyr.toUpperCase();
                        String hash = computeSubjectsHash(subjects, sgpaStr, cgpaStr);

                        ResultNotificationRecord prev = existingRecords.get(resultKey);
                        boolean isNewOrChanged = (prev == null) || !hash.equals(prev.getSnapshotHash());

                        if (isNewOrChanged) {
                            ResultNotificationRecord rec = prev != null ? prev : new ResultNotificationRecord();
                            rec.setStudentPin(pin);
                            rec.setResultKey(resultKey);
                            rec.setSnapshotHash(hash);
                            rec.setExamMonthYear(emyr);
                            rec.setSemester(sem);
                            rec.setSgpa(sgpaStr);
                            rec.setCgpa(cgpaStr);
                            rec.setNotifiedAt(LocalDateTime.now());
                            recordsToSave.add(rec);

                            boolean shouldSendEmail = hadPriorHistory
                                || (sendLatestOnFirstScan && groupKey.equals(newestGroupKey));

                            if (shouldSendEmail) {
                                detectedCount++;
                                notifiedExamSemPairs.add((emyr + "|" + sem).toUpperCase());
                                if (student.getEmail() != null && !student.getEmail().isBlank()) {
                                    boolean isUpdate = prev != null;
                                    ResultEmailPayload payload = buildConsolidatedEmailPayload(
                                        student, info, cgpaInfo, sem, emyr, sgpaStr, cgpaStr, subjects, isUpdate
                                    );
                                    payloads.add(payload);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Consolidated check skipped for PIN {}: {}", pin, e.getMessage());
        }

        // 2. Also check live Semester Report for latest SBTET exam session (catches results released before Consolidated sync)
        if (latestSession != null && latestSession.getSbtetId() != null) {
            try {
                Integer schemeId = resolveSchemeId(student.getSchemeCode(), schemeMap);
                Integer semYearId = resolveSemId(student.getCurrentSemester(), semesterMap);
                if (schemeId != null && semYearId != null) {
                    Map<String, Object> semRes = sbtetClient.getSemesterResults(
                        latestSession.getSbtetId(), pin, schemeId, semYearId, 1
                    );
                    if (semRes != null && Boolean.TRUE.equals(semRes.get("success"))) {
                        Object rawReport = semRes.get("studentWiseReport");
                        List<Map<String, Object>> semSubjects = toMapList(rawReport);
                        if (!semSubjects.isEmpty()) {
                            if (snapshotService != null) {
                                snapshotService.saveValue(
                                        SbtetResultService.SNAPSHOT_SEMESTER_RESULTS,
                                        SbtetResultService.buildSemesterKey(
                                                latestSession.getSbtetId(), pin, schemeId, semYearId, 1),
                                        semRes
                                );
                            }
                            Map<String, Object> info = toMap(semRes.get("studentInfo"));
                            Map<String, Object> sgpaInfo = toMap(semRes.get("studentSGPACGPAInfo"));
                            Map<String, Object> totalInfo = toMap(semRes.get("studentSubjectTotal"));

                            String emyr = strOr(info.get("ExamMonthYear"), latestSession.getExamYearMonth());
                            String semLabel = strOr(info.get("Sem"), strOr(info.get("SemYear"), student.getCurrentSemester()));
                            String sgpaStr = strOr(sgpaInfo.get("SGPA"), "N/A");
                            String cgpaStr = strOr(sgpaInfo.get("CGPA"), "N/A");

                            String resultKey = "SEM|" + latestSession.getSbtetId() + "|" + semYearId;
                            String hash = computeSubjectsHash(semSubjects, sgpaStr, cgpaStr);
                            ResultNotificationRecord prev = existingRecords.get(resultKey);
                            boolean isNewOrChanged = (prev == null) || !hash.equals(prev.getSnapshotHash());

                            if (isNewOrChanged) {
                                ResultNotificationRecord rec = prev != null ? prev : new ResultNotificationRecord();
                                rec.setStudentPin(pin);
                                rec.setResultKey(resultKey);
                                rec.setSnapshotHash(hash);
                                rec.setExamMonthYear(emyr);
                                rec.setSemester(semLabel);
                                rec.setSgpa(sgpaStr);
                                rec.setCgpa(cgpaStr);
                                rec.setNotifiedAt(LocalDateTime.now());
                                recordsToSave.add(rec);

                                String pairKey = (emyr + "|" + semLabel).toUpperCase();
                                boolean alreadyNotifiedThisRun = notifiedExamSemPairs.contains(pairKey);
                                boolean shouldSend = !alreadyNotifiedThisRun && (hadPriorHistory || sendLatestOnFirstScan);

                                if (shouldSend && student.getEmail() != null && !student.getEmail().isBlank()) {
                                    detectedCount++;
                                    payloads.add(buildSemesterEmailPayload(
                                        student, info, sgpaInfo, totalInfo, emyr, semLabel, sgpaStr, cgpaStr, semSubjects, prev != null
                                    ));
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("Semester report check skipped for PIN {}: {}", pin, e.getMessage());
            }
        }

        return new StudentCheckOutcome(student, updatedStudent, detectedCount, recordsToSave, payloads);
    }

    private List<String> syncLiveExamSessionsSafe() {
        List<String> discovered = new ArrayList<>();
        for (int studentTypeId : new int[]{1, 2}) {
            try {
                JsonNode node = sbtetClient.getExamMonthYear(studentTypeId);
                if (snapshotService != null && node != null && node.path("Table1").isArray() && !node.path("Table1").isEmpty()) {
                    snapshotService.saveValue("FEE_MONTHS", String.valueOf(studentTypeId), node);
                }
                JsonNode rows = node.has("Table1") ? node.path("Table1") : (node.has("Table") ? node.path("Table") : node);
                if (rows != null && rows.isArray()) {
                    for (JsonNode row : rows) {
                        int id = row.path("Id").asInt(row.path("ExamMonthYearId").asInt(0));
                        String label = row.path("ExamYearMonth").asText(row.path("ExamMonthYear").asText("")).trim();
                        if (id > 0 && !label.isEmpty() && examMonthYearRepository.findBySbtetId(id).isEmpty()) {
                            SbtetExamMonthYear created = new SbtetExamMonthYear();
                            created.setSbtetId(id);
                            created.setExamYearMonth(label);
                            created.setActive(true);
                            examMonthYearRepository.save(created);
                            discovered.add(label + " (#" + id + ")");
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("Could not refresh ExamMonthYear (type {}) from SBTET: {}", studentTypeId, e.getMessage());
            }
        }
        return discovered;
    }

    private void safeCreatePortalNotification(Student student, ResultEmailPayload payload) {
        try {
            notificationService.sendNotification(
                student,
                "Results Released: " + payload.semester() + " (" + payload.examMonthYear() + ")",
                "Your SBTET " + payload.semester() + " (" + payload.examMonthYear()
                    + ") marks card has been released and emailed to " + student.getEmail() + ".",
                "RESULT_ANNOUNCED",
                "/student/results"
            );
        } catch (Exception e) {
            log.warn("Could not save portal result notification for {}: {}", student.getPin(), e.getMessage());
        }
    }

    private ResultEmailPayload buildConsolidatedEmailPayload(
        Student student,
        Map<String, Object> info,
        Map<String, Object> cgpaInfo,
        String semester,
        String examMonthYear,
        String sgpa,
        String cgpa,
        List<Map<String, Object>> subjects,
        boolean isUpdate
    ) {
        String name = strOr(info.get("name"), student.getFullName());
        String pin = student.getPin();
        String branch = strOr(info.get("branch"), student.getBranch() != null ? student.getBranch().getCode() : "-");
        String scheme = strOr(info.get("scheme"), student.getSchemeCode());
        String center = strOr(info.get("centerName"), student.getCollege() != null ? student.getCollege().getName() : "Government Polytechnic");
        String totalCredits = strOr(cgpaInfo.get("creditsGained"), "-") + " / " + strOr(cgpaInfo.get("totalCredits"), "-");

        long fails = subjects.stream()
            .filter(s -> {
                String r = str(s.get("result")).toUpperCase();
                return r.equals("F") || r.equals("AB") || r.equals("FAIL");
            })
            .count();

        String statusTag = fails == 0 ? "PASS" : ("BACKLOG / RE-APPEAR (" + fails + " Subject" + (fails > 1 ? "s" : "") + ")");
        String subjectLine = (isUpdate ? "[PolyConnect SBTET] Updated Marks Card Released: " : "[PolyConnect SBTET] New Results Released: ")
            + semester + " (" + examMonthYear + ") — " + pin;

        StringBuilder text = new StringBuilder();
        text.append("STATE BOARD OF TECHNICAL EDUCATION AND TRAINING, TELANGANA\n");
        text.append(isUpdate ? "UPDATED RESULTS CARD NOTIFICATION\n\n" : "NEW RESULTS RELEASED — OFFICIAL MARKS CARD\n\n");
        text.append("Student Name : ").append(name).append("\n");
        text.append("PIN          : ").append(pin).append("\n");
        text.append("Scheme/Branch: ").append(scheme).append(" / ").append(branch).append("\n");
        text.append("Institution  : ").append(center).append("\n");
        text.append("Semester     : ").append(semester).append(" (").append(examMonthYear).append(")\n");
        text.append("SGPA / CGPA  : ").append(sgpa).append(" / ").append(cgpa).append("\n");
        text.append("Result       : ").append(statusTag).append("\n\n");
        text.append(String.format("%-10s %-34s %-5s %-5s %-5s %-6s %-5s %-6s%n",
            "CODE", "SUBJECT", "MID1", "MID2", "INT", "END", "TOT", "RES"));
        text.append("-".repeat(82)).append("\n");
        for (Map<String, Object> s : subjects) {
            String subName = str(s.get("subjectName"));
            if (subName.length() > 33) subName = subName.substring(0, 30) + "...";
            text.append(String.format("%-10s %-34s %-5s %-5s %-5s %-6s %-5s %-6s%n",
                str(s.get("subjectCode")),
                subName,
                strOr(s.get("mid1Marks"), "-"),
                strOr(s.get("mid2Marks"), "-"),
                strOr(s.get("internalMarks"), "-"),
                strOr(s.get("endExamMarks"), "-"),
                strOr(s.get("subjectTotal"), "-"),
                strOr(s.get("result"), "-") + " (" + strOr(s.get("grade"), "-") + ")"
            ));
        }
        text.append("\nView & Print Full Official Card: ").append(frontendUrl).append("/Results/consolidatedResults\n");

        List<Map<String, String>> normalizedRows = new ArrayList<>();
        for (Map<String, Object> s : subjects) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("code", str(s.get("subjectCode")));
            row.put("name", str(s.get("subjectName")));
            row.put("mid1", strOr(s.get("mid1Marks"), "-"));
            row.put("mid2", strOr(s.get("mid2Marks"), "-"));
            row.put("internal", strOr(s.get("internalMarks"), "-"));
            row.put("endExam", strOr(s.get("endExamMarks"), "-"));
            row.put("total", strOr(s.get("subjectTotal"), "-"));
            row.put("grade", strOr(s.get("grade"), "-"));
            row.put("result", strOr(s.get("result"), "-"));
            normalizedRows.add(row);
        }

        String html = renderResultsCardHtml(
            name, pin, scheme, branch, center, semester, examMonthYear,
            sgpa, cgpa, totalCredits, statusTag, fails == 0, isUpdate, normalizedRows
        );

        return new ResultEmailPayload(student.getEmail(), name, pin, examMonthYear, semester, subjectLine, text.toString(), html);
    }

    private ResultEmailPayload buildSemesterEmailPayload(
        Student student,
        Map<String, Object> info,
        Map<String, Object> sgpaInfo,
        Map<String, Object> totalInfo,
        String examMonthYear,
        String semester,
        String sgpa,
        String cgpa,
        List<Map<String, Object>> subjects,
        boolean isUpdate
    ) {
        String name = strOr(info.get("StudentName"), strOr(info.get("Name"), student.getFullName()));
        String pin = student.getPin();
        String branch = strOr(info.get("BranchCode"), student.getBranch() != null ? student.getBranch().getCode() : "-");
        String scheme = strOr(student.getSchemeCode(), "SBTET");
        String center = strOr(info.get("CollegeName"), student.getCollege() != null ? student.getCollege().getName() : "Government Polytechnic");
        String credits = strOr(totalInfo.get("TotalCreditsEarned"), strOr(sgpaInfo.get("CreditsGained"), "-"));

        long fails = subjects.stream()
            .filter(s -> {
                String r = str(s.get("Result")).toUpperCase();
                if (r.isEmpty()) r = str(s.get("ExamStatus")).toUpperCase();
                return r.equals("F") || r.equals("AB") || r.equals("FAIL");
            })
            .count();

        String statusTag = fails == 0 ? "PASS" : ("BACKLOG / RE-APPEAR (" + fails + " Subject" + (fails > 1 ? "s" : "") + ")");
        String subjectLine = (isUpdate ? "[PolyConnect SBTET] Updated Semester Result: " : "[PolyConnect SBTET] New Semester Results Released: ")
            + semester + " (" + examMonthYear + ") — " + pin;

        List<Map<String, String>> normalizedRows = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        text.append("STATE BOARD OF TECHNICAL EDUCATION AND TRAINING, TELANGANA\n");
        text.append("NEW SEMESTER RESULTS RELEASED — ").append(semester).append(" (").append(examMonthYear).append(")\n\n");
        text.append("Name: ").append(name).append(" | PIN: ").append(pin).append(" | SGPA: ").append(sgpa).append(" | CGPA: ").append(cgpa).append("\n\n");

        for (Map<String, Object> s : subjects) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("code", strOr(s.get("SubjectCode"), str(s.get("Subject_Code"))));
            row.put("name", strOr(s.get("SubjectName"), "-"));
            row.put("mid1", strOr(s.get("Mid1Marks"), "-"));
            row.put("mid2", strOr(s.get("Mid2Marks"), "-"));
            row.put("internal", strOr(s.get("InternalMarks"), "-"));
            row.put("endExam", strOr(s.get("EndExamMarks"), "-"));
            row.put("total", strOr(s.get("SubjectTotal"), strOr(s.get("TotalMarks"), "-")));
            row.put("grade", strOr(s.get("HybridGrade"), strOr(s.get("Grade"), "-")));
            row.put("result", strOr(s.get("Result"), strOr(s.get("ExamStatus"), "-")));
            normalizedRows.add(row);
            text.append(row.get("code")).append(" - ").append(row.get("name"))
                .append(" | Total: ").append(row.get("total"))
                .append(" | Grade: ").append(row.get("grade"))
                .append(" | ").append(row.get("result")).append("\n");
        }
        text.append("\nView & Print Full Official Card: ").append(frontendUrl).append("/student/results\n");

        String html = renderResultsCardHtml(
            name, pin, scheme, branch, center, semester, examMonthYear,
            sgpa, cgpa, credits, statusTag, fails == 0, isUpdate, normalizedRows
        );

        return new ResultEmailPayload(student.getEmail(), name, pin, examMonthYear, semester, subjectLine, text.toString(), html);
    }

    private String renderResultsCardHtml(
        String name,
        String pin,
        String scheme,
        String branch,
        String center,
        String semester,
        String examMonthYear,
        String sgpa,
        String cgpa,
        String creditsInfo,
        String statusTag,
        boolean passedAll,
        boolean isUpdate,
        List<Map<String, String>> rows
    ) {
        StringBuilder trs = new StringBuilder();
        int idx = 0;
        for (Map<String, String> r : rows) {
            String bg = (idx++ % 2 == 0) ? "#ffffff" : "#f9fbfd";
            String res = r.get("result");
            boolean isPass = "P".equalsIgnoreCase(res) || "PASS".equalsIgnoreCase(res);
            String resColor = isPass ? "#2e7d32" : "#c62828";
            trs.append("<tr style='background:").append(bg).append(";'>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 8px;font-family:monospace;font-weight:700;'>").append(esc(r.get("code"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 8px;'>").append(esc(r.get("name"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;'>").append(esc(r.get("mid1"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;'>").append(esc(r.get("mid2"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;'>").append(esc(r.get("internal"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;'>").append(esc(r.get("endExam"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;font-weight:700;'>").append(esc(r.get("total"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;font-weight:700;'>").append(esc(r.get("grade"))).append("</td>")
               .append("<td style='border:1px solid #d0d7de;padding:7px 6px;text-align:center;font-weight:700;color:").append(resColor).append(";'>").append(esc(res)).append("</td>")
               .append("</tr>");
        }

        String badgeBg = passedAll ? "#dff0d8" : "#f2dede";
        String badgeBorder = passedAll ? "#d6e9c6" : "#ebccd1";
        String badgeText = passedAll ? "#3c763d" : "#a94442";
        String bannerText = isUpdate ? "UPDATED SBTET RESULTS RELEASED" : "NEW SBTET RESULTS RELEASED";

        return "<div style='font-family:Arial,Helvetica,sans-serif;background:#f4f6f9;padding:18px;color:#222;'>"
            + "<div style='max-width:780px;margin:0 auto;background:#ffffff;border:1px solid #bce8f1;border-radius:4px;overflow:hidden;'>"
            + "<div style='background:#0f3d6e;color:#ffffff;padding:16px 20px;text-align:center;'>"
            + "<div style='font-size:11px;letter-spacing:1px;text-transform:uppercase;color:#bce8f1;font-weight:700;'>" + bannerText + "</div>"
            + "<div style='font-size:17px;font-weight:700;margin-top:4px;'>STATE BOARD OF TECHNICAL EDUCATION AND TRAINING, TELANGANA</div>"
            + "<div style='font-size:13px;margin-top:3px;color:#e6f4fb;'>Provisional Memorandum of Marks Card &mdash; " + esc(semester) + " (" + esc(examMonthYear) + ")</div>"
            + "</div>"
            + "<div style='padding:16px 20px;'>"
            + "<table style='width:100%;border-collapse:collapse;margin-bottom:16px;font-size:13px;'>"
            + "<tr><th style='text-align:left;background:#f5f7f9;border:1px solid #d0d7de;padding:7px 10px;width:18%;'>Student Name</th>"
            + "<td style='border:1px solid #d0d7de;padding:7px 10px;font-weight:700;width:32%;'>" + esc(name) + "</td>"
            + "<th style='text-align:left;background:#f5f7f9;border:1px solid #d0d7de;padding:7px 10px;width:18%;'>PIN Number</th>"
            + "<td style='border:1px solid #d0d7de;padding:7px 10px;font-weight:700;color:#0f3d6e;width:32%;'>" + esc(pin) + "</td></tr>"
            + "<tr><th style='text-align:left;background:#f5f7f9;border:1px solid #d0d7de;padding:7px 10px;'>Scheme / Branch</th>"
            + "<td style='border:1px solid #d0d7de;padding:7px 10px;'>" + esc(scheme) + " / " + esc(branch) + "</td>"
            + "<th style='text-align:left;background:#f5f7f9;border:1px solid #d0d7de;padding:7px 10px;'>Exam Session</th>"
            + "<td style='border:1px solid #d0d7de;padding:7px 10px;'>" + esc(examMonthYear) + " (" + esc(semester) + ")</td></tr>"
            + "<tr><th style='text-align:left;background:#f5f7f9;border:1px solid #d0d7de;padding:7px 10px;'>Institution</th>"
            + "<td colspan='3' style='border:1px solid #d0d7de;padding:7px 10px;'>" + esc(center) + "</td></tr>"
            + "</table>"
            + "<table style='width:100%;border-collapse:collapse;font-size:12.5px;margin-bottom:16px;'>"
            + "<thead><tr style='background:#5ca0d3;color:#ffffff;'>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:left;'>Code</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:left;'>Subject Name</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Mid-1</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Mid-2</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Int</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>End</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Total</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Grade</th>"
            + "<th style='border:1px solid #4a8ec2;padding:8px;text-align:center;'>Result</th>"
            + "</tr></thead><tbody>" + trs + "</tbody></table>"
            + "<div style='background:" + badgeBg + ";border:1px solid " + badgeBorder + ";color:" + badgeText + ";padding:12px 14px;border-radius:4px;font-size:13px;margin-bottom:16px;'>"
            + "<strong>Semester Result Summary:</strong> &nbsp; SGPA: <strong>" + esc(sgpa) + "</strong> &nbsp;|&nbsp; Overall CGPA: <strong>" + esc(cgpa) + "</strong> &nbsp;|&nbsp; Credits: <strong>" + esc(creditsInfo) + "</strong> &nbsp;|&nbsp; Status: <strong>" + esc(statusTag) + "</strong>"
            + "</div>"
            + "<div style='text-align:center;margin:18px 0 6px;'>"
            + "<a href='" + esc(frontendUrl) + "/student/results' style='display:inline-block;background:#7cb342;color:#ffffff;text-decoration:none;font-weight:700;font-size:13px;padding:10px 22px;border-radius:3px;'>View &amp; Print Full Marks Card on PolyConnect</a>"
            + "</div>"
            + "<p style='font-size:11.5px;color:#666;text-align:center;margin-top:14px;'>This automated alert was sent by PolyConnect SBTET Results Monitor so you never have to check results manually.</p>"
            + "</div></div></div>";
    }

    private String findNewestGroupKey(Map<String, List<Map<String, Object>>> groups) {
        String bestKey = null;
        int bestSemId = -1;
        for (Map.Entry<String, List<Map<String, Object>>> e : groups.entrySet()) {
            int maxSem = e.getValue().stream()
                .mapToInt(m -> {
                    Object o = m.get("semId");
                    return o instanceof Number n ? n.intValue() : 0;
                })
                .max()
                .orElse(0);
            if (maxSem >= bestSemId) {
                bestSemId = maxSem;
                bestKey = e.getKey();
            }
        }
        return bestKey != null ? bestKey : (groups.isEmpty() ? null : groups.keySet().iterator().next());
    }

    private String computeSubjectsHash(List<Map<String, Object>> subjects, String sgpa, String cgpa) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> lines = new ArrayList<>();
            for (Map<String, Object> s : subjects) {
                String code = strOr(s.get("subjectCode"), str(s.get("SubjectCode")));
                String tot = strOr(s.get("subjectTotal"), str(s.get("SubjectTotal")));
                String grade = strOr(s.get("grade"), str(s.get("HybridGrade")));
                String res = strOr(s.get("result"), strOr(s.get("Result"), str(s.get("ExamStatus"))));
                lines.add(code + ":" + tot + ":" + grade + ":" + res);
            }
            Collections.sort(lines);
            String canonical = String.join("|", lines) + "##SGPA=" + sgpa + "##CGPA=" + cgpa;
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf((subjects.toString() + sgpa + cgpa).hashCode());
        }
    }

    private int countActiveBacklogs(List<Map<String, Object>> reportList) {
        Map<String, String> latestResultBySubject = new HashMap<>();
        for (Map<String, Object> s : reportList) {
            String code = str(s.get("subjectCode"));
            String res = str(s.get("result")).toUpperCase();
            if (!code.isEmpty()) {
                latestResultBySubject.merge(code, res, (oldVal, newVal) -> "P".equals(oldVal) ? "P" : newVal);
            }
        }
        int count = 0;
        for (String res : latestResultBySubject.values()) {
            if ("F".equals(res) || "AB".equals(res) || "FAIL".equals(res)) {
                count++;
            }
        }
        return count;
    }

    private boolean shouldUpdateStudentMetrics(Student student, Double cgpaVal, int backlogs) {
        boolean cgpaChanged = cgpaVal != null && cgpaVal > 0
            && (student.getCgpa() == null || student.getCgpa().compareTo(BigDecimal.valueOf(cgpaVal)) != 0);
        boolean backlogChanged = student.getTotalBacklogs() == null || student.getTotalBacklogs() != backlogs;
        return cgpaChanged || backlogChanged;
    }

    private Integer resolveSchemeId(String schemeCode, Map<String, Integer> schemeMap) {
        if (schemeCode == null || schemeCode.isBlank()) return null;
        return schemeMap.get(schemeCode.trim().toUpperCase());
    }

    private Integer resolveSemId(String semStr, Map<String, Integer> semesterMap) {
        if (semStr == null || semStr.isBlank()) return null;
        String clean = semStr.trim().toUpperCase();
        if (semesterMap.containsKey(clean)) return semesterMap.get(clean);
        String digits = clean.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? null : Integer.parseInt(digits);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object obj) {
        return obj instanceof Map<?, ?> m ? (Map<String, Object>) m : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castList(Object obj) {
        return obj instanceof List<?> l ? (List<Map<String, Object>>) l : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(Object obj) {
        if (obj instanceof Map<?, ?> m) return (Map<String, Object>) m;
        if (obj instanceof JsonNode j && j.isObject()) {
            Map<String, Object> out = new LinkedHashMap<>();
            j.fields().forEachRemaining(e -> out.put(e.getKey(), jsonVal(e.getValue())));
            return out;
        }
        return Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> toMapList(Object obj) {
        if (obj instanceof List<?> l) return (List<Map<String, Object>>) l;
        if (obj instanceof JsonNode j && j.isArray()) {
            List<Map<String, Object>> out = new ArrayList<>();
            j.forEach(item -> out.add(toMap(item)));
            return out;
        }
        return Collections.emptyList();
    }

    private Object jsonVal(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (n.isNumber()) return n.numberValue();
        if (n.isBoolean()) return n.booleanValue();
        return n.asText();
    }

    private Double parseDoubleObj(Object obj) {
        if (obj instanceof Number n) return n.doubleValue();
        if (obj != null) {
            try { return Double.parseDouble(obj.toString().trim()); } catch (Exception ignored) {}
        }
        return null;
    }

    private String str(Object obj) {
        return obj == null ? "" : obj.toString().trim();
    }

    private String strOr(Object obj, String fallback) {
        String s = str(obj);
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? fallback : s;
    }

    private String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
