package com.polyconnect.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.entity.Attendance;
import com.polyconnect.entity.DiplomaSubjectProgress;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.AttendanceRepository;
import com.polyconnect.repository.DiplomaSubjectProgressRepository;
import com.polyconnect.repository.StudentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Computes and synchronizes end-to-end Diploma Academic Progress, Semester-Wise Status,
 * Backlog Centre clearance history, and SBTET Regulation Readiness strictly from live
 * SBTET results & database records (zero dummy data, zero double-counting).
 */
@Service
public class DiplomaProgressService {

    private static final Logger log = LoggerFactory.getLogger(DiplomaProgressService.class);
    private static final Pattern DIGITS = Pattern.compile("(\\d+)");
    private static final Set<String> BACKLOG_CODES = Set.of("F", "AB", "FAIL", "A", "MP", "D", "W");

    private final DiplomaSubjectProgressRepository progressRepository;
    private final SbtetResultService sbtetResultService;
    private final StudentRepository studentRepository;
    private final AttendanceRepository attendanceRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    public DiplomaProgressService(
            DiplomaSubjectProgressRepository progressRepository,
            SbtetResultService sbtetResultService,
            StudentRepository studentRepository,
            AttendanceRepository attendanceRepository,
            ObjectMapper objectMapper
    ) {
        this.progressRepository = progressRepository;
        this.sbtetResultService = sbtetResultService;
        this.studentRepository = studentRepository;
        this.attendanceRepository = attendanceRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Fetches fresh SBTET consolidated results for this student outside DB transactions,
     * synchronizes normalized per-subject progress + attempt history into DB, and returns
     * the full structured Diploma Progress Tracker response.
     */
    public Map<String, Object> getOrSyncDiplomaProgress(Student student, boolean forceLiveFetch) {
        Map<String, Object> livePayload = null;
        String syncSource = "CACHED_DB";

        if (forceLiveFetch && student.getPin() != null && !student.getPin().isBlank()) {
            try {
                livePayload = sbtetResultService.fetchConsolidatedResults(student.getPin().trim());
                if (livePayload != null && Boolean.TRUE.equals(livePayload.get("success"))) {
                    syncFromConsolidatedPayload(student, livePayload);
                    syncSource = "LIVE_SBTET_SYNC";
                }
            } catch (Exception ex) {
                log.warn("Live SBTET fetch unavailable for PIN {} during Diploma Progress sync: {}",
                        student.getPin(), ex.getMessage());
            }
        }

        List<DiplomaSubjectProgress> dbRows =
                progressRepository.findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(student.getId());

        if (dbRows.isEmpty() && !forceLiveFetch && student.getPin() != null && !student.getPin().isBlank()) {
            try {
                livePayload = sbtetResultService.fetchConsolidatedResults(student.getPin().trim());
                if (livePayload != null && Boolean.TRUE.equals(livePayload.get("success"))) {
                    syncFromConsolidatedPayload(student, livePayload);
                    dbRows = progressRepository.findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(student.getId());
                    syncSource = "LIVE_SBTET_SYNC";
                }
            } catch (Exception ex) {
                log.debug("Initial consolidated sync skipped: {}", ex.getMessage());
            }
        }

        return buildTrackerResponse(student, dbRows, livePayload, syncSource);
    }

    /**
     * Automatically syncs a student's consolidated SBTET payload (invoked from Results module,
     * ResultAutomationService, and Progress Tracker). Never counts a subject twice and preserves
     * all previous examination attempts.
     */
    @Transactional
    public void syncFromConsolidatedPayload(Student student, Map<String, Object> consolidatedPayload) {
        if (student == null || consolidatedPayload == null) return;
        List<Map<String, Object>> reportList = castList(consolidatedPayload.get("reportList"));
        Map<String, Object> cgpaInfo = castMap(consolidatedPayload.get("cgpaInfo"));
        Map<String, Object> studentInfo = castMap(consolidatedPayload.get("studentInfo"));

        String schemeCode = strOr(studentInfo.get("scheme"), student.getSchemeCode());

        if (reportList.isEmpty()) {
            return;
        }

        // Group raw rows by unique subject key (semId | subjectCode)
        Map<String, List<Map<String, Object>>> byUniqueSubject = new LinkedHashMap<>();
        for (Map<String, Object> row : reportList) {
            int semId = parseInt(row.get("semId"), parseSemDigits(str(row.get("semester"))));
            if (semId <= 0) semId = 1;
            String code = str(row.get("subjectCode")).toUpperCase(Locale.ROOT);
            if (code.isBlank()) continue;
            String key = semId + "|" + code;
            byUniqueSubject.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int activeBacklogsCount = 0;

        for (Map.Entry<String, List<Map<String, Object>>> entry : byUniqueSubject.entrySet()) {
            List<Map<String, Object>> rawAttempts = entry.getValue();
            int semId = parseInt(rawAttempts.get(0).get("semId"), parseSemDigits(str(rawAttempts.get(0).get("semester"))));
            if (semId <= 0) semId = 1;
            String subjectCode = str(rawAttempts.get(0).get("subjectCode")).toUpperCase(Locale.ROOT);
            String semLabel = strOr(rawAttempts.get(0).get("semester"), semId + "SEM");
            String subjectName = strOr(rawAttempts.get(0).get("subjectName"), subjectCode);
            int subjectOrder = parseInt(rawAttempts.get(0).get("subjectOrder"), 0);

            DiplomaSubjectProgress entity = progressRepository
                    .findByStudentIdAndSemIdAndSubjectCode(student.getId(), semId, subjectCode)
                    .orElseGet(DiplomaSubjectProgress::new);

            // Preserve earlier stored attempts and merge new ones without duplicates
            List<Map<String, Object>> mergedAttempts = new ArrayList<>();
            if (entity.getAttemptsHistoryJson() != null && !entity.getAttemptsHistoryJson().isBlank()) {
                try {
                    mergedAttempts.addAll(objectMapper.readValue(
                            entity.getAttemptsHistoryJson(), new TypeReference<List<Map<String, Object>>>() {}
                    ));
                } catch (Exception ignored) {}
            }

            Set<String> seenAttemptKeys = new HashSet<>();
            for (Map<String, Object> existingAtt : mergedAttempts) {
                seenAttemptKeys.add(attemptKey(existingAtt));
            }

            for (Map<String, Object> r : rawAttempts) {
                Map<String, Object> att = new LinkedHashMap<>();
                att.put("examMonthYear", strOr(r.get("examMonthYear"), "-"));
                att.put("wholeOrSupply", normalizeRS(str(r.get("wholeOrSupply"))));
                att.put("mid1Marks", strOr(r.get("mid1Marks"), "0"));
                att.put("mid2Marks", strOr(r.get("mid2Marks"), "0"));
                att.put("internalMarks", strOr(r.get("internalMarks"), "0"));
                att.put("endExamMarks", strOr(r.get("endExamMarks"), "0"));
                att.put("subjectTotal", strOr(r.get("subjectTotal"), "0"));
                att.put("grade", strOr(r.get("grade"), "-"));
                att.put("gradePoint", parseInt(r.get("gradePoint"), 0));
                att.put("creditsGained", parseDouble(r.get("creditsGained"), 0.0));
                att.put("maxCredits", parseDouble(r.get("maxCredits"), 0.0));
                att.put("result", strOr(r.get("result"), "-").toUpperCase(Locale.ROOT));

                String ak = attemptKey(att);
                if (seenAttemptKeys.add(ak)) {
                    mergedAttempts.add(att);
                }
            }

            // Evaluate final non-duplicate subject status across ALL preserved attempts
            Map<String, Object> winningPassAttempt = null;
            boolean anyBacklogAttempt = false;
            for (Map<String, Object> att : mergedAttempts) {
                String res = str(att.get("result")).toUpperCase(Locale.ROOT);
                if (isPassResult(res)) {
                    winningPassAttempt = att;
                } else if (isBacklogResult(res)) {
                    anyBacklogAttempt = true;
                }
            }

            String finalStatus;
            Map<String, Object> displayAttempt;
            if (winningPassAttempt != null) {
                finalStatus = "PASSED";
                displayAttempt = winningPassAttempt;
            } else if (anyBacklogAttempt) {
                finalStatus = "BACKLOG";
                displayAttempt = mergedAttempts.get(mergedAttempts.size() - 1);
                activeBacklogsCount++;
            } else {
                finalStatus = "NOT_ATTEMPTED";
                displayAttempt = mergedAttempts.get(mergedAttempts.size() - 1);
            }

            entity.setStudentId(student.getId());
            entity.setPin(student.getPin());
            entity.setSchemeCode(truncate(schemeCode, 20));
            entity.setSemId(semId);
            entity.setSemesterLabel(truncate(semLabel, 20));
            entity.setSubjectCode(truncate(subjectCode, 40));
            entity.setSubjectName(truncate(subjectName, 200));
            entity.setSubjectOrder(subjectOrder);
            entity.setLatestStatus(finalStatus);
            entity.setAttemptCount(mergedAttempts.size());
            entity.setHadBacklog(anyBacklogAttempt);
            entity.setClearedBacklog("PASSED".equals(finalStatus) && anyBacklogAttempt);
            entity.setClearedExamMonthYear(
                    entity.isClearedBacklog() ? truncate(str(displayAttempt.get("examMonthYear")), 60) : null
            );

            entity.setMid1Marks(truncate(strOr(displayAttempt.get("mid1Marks"), "0"), 20));
            entity.setMid2Marks(truncate(strOr(displayAttempt.get("mid2Marks"), "0"), 20));
            entity.setInternalMarks(truncate(strOr(displayAttempt.get("internalMarks"), "0"), 20));
            entity.setEndExamMarks(truncate(strOr(displayAttempt.get("endExamMarks"), "0"), 20));
            entity.setSubjectTotal(truncate(strOr(displayAttempt.get("subjectTotal"), "0"), 20));
            entity.setHybridGrade(truncate(strOr(displayAttempt.get("grade"), "-"), 20));
            entity.setGradePoint(parseInt(displayAttempt.get("gradePoint"), 0));
            entity.setMaxCredits(parseDouble(displayAttempt.get("maxCredits"), 0.0));
            entity.setCreditsGained(parseDouble(displayAttempt.get("creditsGained"), 0.0));
            entity.setLatestExamMonthYear(truncate(strOr(displayAttempt.get("examMonthYear"), "-"), 60));
            entity.setWholeOrSupply(truncate(strOr(displayAttempt.get("wholeOrSupply"), "R"), 10));
            entity.setSyncedAt(now);

            try {
                entity.setAttemptsHistoryJson(objectMapper.writeValueAsString(mergedAttempts));
            } catch (Exception e) {
                entity.setAttemptsHistoryJson("[]");
            }

            progressRepository.save(entity);
        }

        // Auto-sync Student summary CGPA & totalBacklogs when backlog changes / clears
        Double cgpaVal = parseDoubleNullable(cgpaInfo.get("cgpa"));
        boolean changed = false;
        if (cgpaVal != null && cgpaVal > 0 && (student.getCgpa() == null || student.getCgpa().compareTo(BigDecimal.valueOf(cgpaVal)) != 0)) {
            student.setCgpa(BigDecimal.valueOf(cgpaVal));
            changed = true;
        }
        if (student.getTotalBacklogs() == null || student.getTotalBacklogs() != activeBacklogsCount) {
            student.setTotalBacklogs(activeBacklogsCount);
            changed = true;
        }
        if (changed) {
            studentRepository.save(student);
        }
    }

    public Map<String, Object> buildTrackerResponse(
            Student student,
            List<DiplomaSubjectProgress> dbRows,
            Map<String, Object> livePayload,
            String syncSource
    ) {
        Map<String, Object> cgpaInfo = livePayload != null ? castMap(livePayload.get("cgpaInfo")) : Collections.emptyMap();
        List<Map<String, Object>> semBreakdown = livePayload != null ? castList(livePayload.get("semesterBreakdown")) : Collections.emptyList();

        Map<Integer, String> liveSgpaBySem = new HashMap<>();
        for (Map<String, Object> sb : semBreakdown) {
            int sid = parseInt(sb.get("semId"), parseSemDigits(str(sb.get("semester"))));
            if (sid > 0 && sb.get("sgpa") != null) {
                liveSgpaBySem.put(sid, str(sb.get("sgpa")));
            }
        }

        int currentSemNum = Math.max(1, Math.min(6, parseSemDigits(student.getCurrentSemester())));
        boolean isLateralEntry = false;
        if (!dbRows.isEmpty()) {
            int minSemPresent = dbRows.stream().mapToInt(DiplomaSubjectProgress::getSemId).min().orElse(1);
            // Lateral entry students in Telangana Diploma join in 3SEM (no 1SEM/2SEM exams)
            if (minSemPresent >= 3) {
                isLateralEntry = true;
            }
        }
        int startSem = isLateralEntry ? 3 : 1;
        int totalExpectedSemesters = 6 - startSem + 1;

        Map<Integer, List<DiplomaSubjectProgress>> bySem = new LinkedHashMap<>();
        for (int s = startSem; s <= 6; s++) {
            bySem.put(s, new ArrayList<>());
        }
        for (DiplomaSubjectProgress row : dbRows) {
            bySem.computeIfAbsent(row.getSemId(), k -> new ArrayList<>()).add(row);
        }

        int passedSubjects = 0;
        int pendingBacklogs = 0;
        int notAttemptedSubjects = 0;
        int completedSemestersCount = 0;
        int attemptedSemestersCount = 0;
        int upcomingSemestersCount = 0;

        List<Map<String, Object>> semestersOut = new ArrayList<>();
        List<Map<String, Object>> activeBacklogsList = new ArrayList<>();
        List<Map<String, Object>> clearedBacklogsList = new ArrayList<>();
        int totalAttemptsLogged = 0;

        for (Map.Entry<Integer, List<DiplomaSubjectProgress>> semEntry : bySem.entrySet()) {
            int semId = semEntry.getKey();
            List<DiplomaSubjectProgress> subs = semEntry.getValue();

            List<Map<String, Object>> subjectDtos = new ArrayList<>();
            int semPassed = 0;
            int semBacklog = 0;
            int semNotAttempted = 0;
            double semCreditsEarned = 0.0;
            double semMaxCredits = 0.0;
            double semTotalPoints = 0.0;

            for (DiplomaSubjectProgress sp : subs) {
                List<Map<String, Object>> attempts = parseAttempts(sp.getAttemptsHistoryJson());
                totalAttemptsLogged += Math.max(1, sp.getAttemptCount());

                if ("PASSED".equals(sp.getLatestStatus())) {
                    passedSubjects++;
                    semPassed++;
                } else if ("BACKLOG".equals(sp.getLatestStatus())) {
                    pendingBacklogs++;
                    semBacklog++;
                } else {
                    notAttemptedSubjects++;
                    semNotAttempted++;
                }

                semCreditsEarned += sp.getCreditsGained() != null ? sp.getCreditsGained() : 0.0;
                double mc = (sp.getMaxCredits() != null && sp.getMaxCredits() > 0)
                        ? sp.getMaxCredits()
                        : (sp.getCreditsGained() != null ? sp.getCreditsGained() : 0.0);
                semMaxCredits += mc;
                semTotalPoints += (sp.getGradePoint() != null ? sp.getGradePoint() : 0) * mc;

                Map<String, Object> subjDto = new LinkedHashMap<>();
                subjDto.put("subjectCode", sp.getSubjectCode());
                subjDto.put("subjectName", sp.getSubjectName());
                subjDto.put("semId", sp.getSemId());
                subjDto.put("semester", sp.getSemesterLabel());
                subjDto.put("status", sp.getLatestStatus());
                subjDto.put("attemptCount", sp.getAttemptCount());
                subjDto.put("hadBacklog", sp.isHadBacklog());
                subjDto.put("clearedBacklog", sp.isClearedBacklog());
                subjDto.put("clearedExamMonthYear", sp.getClearedExamMonthYear());
                subjDto.put("mid1Marks", sp.getMid1Marks());
                subjDto.put("mid2Marks", sp.getMid2Marks());
                subjDto.put("internalMarks", sp.getInternalMarks());
                subjDto.put("endExamMarks", sp.getEndExamMarks());
                subjDto.put("subjectTotal", sp.getSubjectTotal());
                subjDto.put("grade", sp.getHybridGrade());
                subjDto.put("gradePoint", sp.getGradePoint());
                subjDto.put("creditsGained", sp.getCreditsGained());
                subjDto.put("maxCredits", mc);
                subjDto.put("latestExamMonthYear", sp.getLatestExamMonthYear());
                subjDto.put("attempts", attempts);
                subjectDtos.add(subjDto);

                if ("BACKLOG".equals(sp.getLatestStatus())) {
                    activeBacklogsList.add(subjDto);
                } else if (sp.isClearedBacklog()) {
                    clearedBacklogsList.add(subjDto);
                }
            }

            String semStatus;
            int semProgressPct = 0;
            if (subs.isEmpty()) {
                semStatus = (semId == currentSemNum) ? "UPCOMING" : (semId > currentSemNum ? "UPCOMING" : "NOT_ATTEMPTED");
                if (semId >= currentSemNum) {
                    upcomingSemestersCount++;
                }
            } else {
                attemptedSemestersCount++;
                if (semBacklog > 0) {
                    semStatus = "BACKLOG_PENDING";
                } else if (semNotAttempted > 0) {
                    semStatus = "IN_PROGRESS";
                } else {
                    semStatus = "COMPLETED";
                    completedSemestersCount++;
                }
                semProgressPct = (int) Math.round((semPassed * 100.0) / subs.size());
            }

            String computedSgpa = liveSgpaBySem.get(semId);
            if ((computedSgpa == null || computedSgpa.equalsIgnoreCase("NaN") || computedSgpa.equalsIgnoreCase("N/A")) && semCreditsEarned > 0) {
                computedSgpa = String.format(Locale.US, "%.2f", semTotalPoints / semCreditsEarned);
            }

            Map<String, Object> semOut = new LinkedHashMap<>();
            semOut.put("semId", semId);
            semOut.put("semester", semId + "SEM");
            semOut.put("status", semStatus);
            semOut.put("sgpa", computedSgpa != null ? computedSgpa : "—");
            semOut.put("totalSubjects", subs.size());
            semOut.put("passedSubjects", semPassed);
            semOut.put("backlogCount", semBacklog);
            semOut.put("notAttemptedCount", semNotAttempted);
            semOut.put("creditsEarned", Math.round(semCreditsEarned * 100.0) / 100.0);
            semOut.put("maxCredits", Math.round(semMaxCredits * 100.0) / 100.0);
            semOut.put("progressPercentage", semProgressPct);
            semOut.put("subjects", subjectDtos);
            semestersOut.add(semOut);
        }

        int totalKnownSubjects = dbRows.size();
        int avgSubjectsPerSem = attemptedSemestersCount > 0
                ? Math.max(1, (int) Math.round((double) totalKnownSubjects / attemptedSemestersCount))
                : 0;
        int upcomingSubjectsEstimate = upcomingSemestersCount * avgSubjectsPerSem;
        int remainingSubjectsCount = pendingBacklogs + notAttemptedSubjects + upcomingSubjectsEstimate;
        int totalEstimatedDiplomaSubjects = totalKnownSubjects + upcomingSubjectsEstimate;

        int overallProgressPct = 0;
        if (totalEstimatedDiplomaSubjects > 0) {
            overallProgressPct = Math.min(100, (int) Math.round((passedSubjects * 100.0) / totalEstimatedDiplomaSubjects));
        }

        Double cgpa = parseDoubleNullable(cgpaInfo.get("cgpa"));
        if (cgpa == null && student.getCgpa() != null) {
            cgpa = student.getCgpa().doubleValue();
        }
        double creditsGained = parseDouble(cgpaInfo.get("creditsGained"),
                dbRows.stream().mapToDouble(r -> r.getCreditsGained() != null ? r.getCreditsGained() : 0.0).sum());
        double totalCredits = parseDouble(cgpaInfo.get("totalCredits"),
                dbRows.stream().mapToDouble(r -> r.getMaxCredits() != null ? r.getMaxCredits() : 0.0).sum());

        // Backlog clearance rate
        int totalBacklogsEver = activeBacklogsList.size() + clearedBacklogsList.size();
        int clearanceRatePct = totalBacklogsEver == 0 ? 100 : (int) Math.round((clearedBacklogsList.size() * 100.0) / totalBacklogsEver);

        // SBTET Regulation Completion Readiness
        Map<String, Object> readiness = evaluateReadiness(
                student, dbRows, pendingBacklogs, completedSemestersCount, totalExpectedSemesters, upcomingSemestersCount, isLateralEntry
        );

        LocalDateTime lastSynced = dbRows.stream()
                .map(DiplomaSubjectProgress::getSyncedAt)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("studentPin", student.getPin());
        result.put("studentName", student.getFullName());
        result.put("schemeCode", student.getSchemeCode());
        result.put("branchCode", student.getBranch() != null ? student.getBranch().getCode() : "");
        result.put("branchName", student.getBranch() != null ? student.getBranch().getName() : "");
        result.put("currentSemester", student.getCurrentSemester());
        result.put("lateralEntry", isLateralEntry);
        result.put("syncSource", syncSource);
        result.put("lastSyncedAt", lastSynced);

        result.put("overallProgressPercentage", overallProgressPct);
        result.put("cgpa", cgpa != null ? Math.round(cgpa * 100.0) / 100.0 : null);
        result.put("creditsGained", Math.round(creditsGained * 100.0) / 100.0);
        result.put("totalCredits", Math.round(totalCredits * 100.0) / 100.0);

        result.put("totalSubjects", totalKnownSubjects);
        result.put("passedSubjects", passedSubjects);
        result.put("pendingBacklogs", pendingBacklogs);
        result.put("notAttemptedSubjects", notAttemptedSubjects);
        result.put("upcomingSemestersCount", upcomingSemestersCount);
        result.put("remainingSubjectsEstimate", remainingSubjectsCount);
        result.put("completedSemestersCount", completedSemestersCount);
        result.put("totalExpectedSemesters", totalExpectedSemesters);

        result.put("semesters", semestersOut);
        result.put("backlogCentre", Map.of(
                "activeBacklogs", activeBacklogsList,
                "clearedBacklogs", clearedBacklogsList,
                "activeCount", activeBacklogsList.size(),
                "clearedCount", clearedBacklogsList.size(),
                "totalAttemptsLogged", totalAttemptsLogged,
                "clearanceRatePercentage", clearanceRatePct
        ));
        result.put("readiness", readiness);

        return result;
    }

    private Map<String, Object> evaluateReadiness(
            Student student,
            List<DiplomaSubjectProgress> dbRows,
            int pendingBacklogs,
            int completedSemestersCount,
            int totalExpectedSemesters,
            int upcomingSemestersCount,
            boolean isLateralEntry
    ) {
        Attendance att = attendanceRepository.findByStudentPin(student.getPin()).orElse(null);
        double examAtt = att != null && att.getExamEligibilityPercentage() != null
                ? att.getExamEligibilityPercentage().doubleValue()
                : -1.0;

        List<Map<String, Object>> checks = new ArrayList<>();
        boolean zeroBacklogs = !dbRows.isEmpty() && pendingBacklogs == 0;
        checks.add(Map.of(
                "label", "Zero Pending Backlogs",
                "passed", zeroBacklogs,
                "detail", dbRows.isEmpty() ? "Awaiting consolidated exam data" : (pendingBacklogs == 0 ? "0 pending backlogs" : pendingBacklogs + " backlog(s) require supplementary clearance")
        ));
        boolean allSemestersCleared = !dbRows.isEmpty() && completedSemestersCount >= totalExpectedSemesters && pendingBacklogs == 0;
        checks.add(Map.of(
                "label", "All Diploma Semesters Cleared",
                "passed", allSemestersCleared,
                "detail", completedSemestersCount + " / " + totalExpectedSemesters + " semesters fully cleared"
                        + (upcomingSemestersCount > 0 ? " (" + upcomingSemestersCount + " upcoming)" : "")
        ));
        boolean attendanceOk = examAtt >= 75.0;
        checks.add(Map.of(
                "label", "SBTET Attendance Cutoff (>= 75%)",
                "passed", attendanceOk,
                "detail", examAtt < 0 ? "Attendance not synced yet" : String.format(Locale.US, "Current Exam Eligibility: %.2f%%", examAtt)
        ));

        String status;
        String title;
        if (dbRows.isEmpty()) {
            status = "AWAITING_SYNC";
            title = "Awaiting Official SBTET Exam Records";
        } else if (allSemestersCleared) {
            status = "ELIGIBLE_FOR_DIPLOMA";
            title = "Eligible for Diploma Certificate Award";
        } else if (pendingBacklogs > 0) {
            status = "BACKLOG_ACTION_REQUIRED";
            title = "Backlog Clearance Required (" + pendingBacklogs + " Subject" + (pendingBacklogs > 1 ? "s" : "") + ")";
        } else if (parseSemDigits(student.getCurrentSemester()) >= 5) {
            status = "ON_TRACK_FINAL_YEAR";
            title = "On Track — Final Year (Zero Backlogs)";
        } else {
            status = "IN_PROGRESS";
            title = "Academic Progression Normal (Zero Backlogs)";
        }

        String scheme = student.getSchemeCode() != null ? student.getSchemeCode().toUpperCase(Locale.ROOT) : "C21";
        String ruleNote = "Per TG SBTET " + scheme + " regulations"
                + (isLateralEntry ? " (Lateral Entry 3SEM–6SEM)" : " (Regular 1SEM–6SEM)")
                + ", passing all theory, practical/lab, and 6th-semester industrial training/project requirements with zero pending backlogs and meeting minimum 75% attendance cutoff (65% condonation) is mandatory for Diploma certification.";

        return Map.of(
                "status", status,
                "title", title,
                "checks", checks,
                "ruleNote", ruleNote
        );
    }

    private List<Map<String, Object>> parseAttempts(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    static boolean isPassResult(String res) {
        return "P".equals(res) || "PASS".equals(res);
    }

    static boolean isBacklogResult(String res) {
        return res != null && BACKLOG_CODES.contains(res.toUpperCase(Locale.ROOT));
    }

    private static String attemptKey(Map<String, Object> att) {
        return str(att.get("examMonthYear")).toUpperCase(Locale.ROOT) + "|"
                + str(att.get("wholeOrSupply")).toUpperCase(Locale.ROOT) + "|"
                + str(att.get("subjectTotal")) + "|"
                + str(att.get("result")).toUpperCase(Locale.ROOT);
    }

    private static String normalizeRS(String val) {
        return "S".equalsIgnoreCase(val) ? "S" : "R";
    }

    private static int parseSemDigits(String s) {
        if (s == null) return 0;
        Matcher m = DIGITS.matcher(s);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static int parseInt(Object o, int fallback) {
        if (o instanceof Number n) return n.intValue();
        if (o != null) {
            try { return Integer.parseInt(o.toString().trim()); } catch (Exception ignored) {}
        }
        return fallback;
    }

    private static double parseDouble(Object o, double fallback) {
        Double d = parseDoubleNullable(o);
        return d != null ? d : fallback;
    }

    private static Double parseDoubleNullable(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o != null) {
            try { return Double.parseDouble(o.toString().trim()); } catch (Exception ignored) {}
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object o) {
        return o instanceof List<?> l ? (List<Map<String, Object>>) l : Collections.emptyList();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String strOr(Object o, String fallback) {
        String s = str(o);
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? fallback : s;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
