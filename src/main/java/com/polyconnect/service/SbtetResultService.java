package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.*;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class SbtetResultService {

    public static final String SNAPSHOT_SEMESTER_RESULTS = "SEMESTER_RESULTS";
    public static final String SNAPSHOT_CONSOLIDATED_RESULTS = "CONSOLIDATED_RESULTS";
    public static final String SNAPSHOT_ATTENDANCE_REPORT = "ATTENDANCE_REPORT";
    public static final String SNAPSHOT_MID_RESULTS = "MID_RESULTS";
    private static final String SNAPSHOT_LIVE_SCHEMES = "DISCOVERY_SCHEMES";
    private static final String SNAPSHOT_LIVE_EXAM_TYPES = "DISCOVERY_EXAM_TYPES";
    private static final String SNAPSHOT_VISITOR_COUNT = "VISITOR_COUNT";
    private static final String SNAPSHOT_SERVICE_COUNTS = "SERVICE_COUNTS";

    private final SbtetClient sbtetClient;
    private final SbtetSchemeRepository schemeRepository;
    private final SbtetExamTypeRepository examTypeRepository;
    private final SbtetSemesterRepository semesterRepository;
    private final SbtetExamMonthYearRepository examMonthYearRepository;

    @Autowired(required = false)
    private SbtetSnapshotService snapshotService;

    @Autowired(required = false)
    private StudentRepository studentRepository;

    @Autowired(required = false)
    private DiplomaSubjectProgressRepository diplomaProgressRepository;

    @Autowired(required = false)
    private AttendanceRepository attendanceRepository;

    @Autowired(required = false)
    private CacheManager cacheManager;

    @Autowired(required = false)
    private ObjectMapper objectMapper = new ObjectMapper();

    public SbtetResultService(
        SbtetClient sbtetClient,
        SbtetSchemeRepository schemeRepository,
        SbtetExamTypeRepository examTypeRepository,
        SbtetSemesterRepository semesterRepository,
        SbtetExamMonthYearRepository examMonthYearRepository
    ) {
        this.sbtetClient = sbtetClient;
        this.schemeRepository = schemeRepository;
        this.examTypeRepository = examTypeRepository;
        this.semesterRepository = semesterRepository;
        this.examMonthYearRepository = examMonthYearRepository;
    }

    public void setResilienceDependencies(
            SbtetSnapshotService snapshotService,
            StudentRepository studentRepository,
            DiplomaSubjectProgressRepository diplomaProgressRepository,
            AttendanceRepository attendanceRepository,
            CacheManager cacheManager,
            ObjectMapper objectMapper
    ) {
        this.snapshotService = snapshotService;
        this.studentRepository = studentRepository;
        this.diplomaProgressRepository = diplomaProgressRepository;
        this.attendanceRepository = attendanceRepository;
        this.cacheManager = cacheManager;
        if (objectMapper != null) {
            this.objectMapper = objectMapper;
        }
    }

    /**
     * Persistent snapshot-backed Semester Results fetch.
     */
    public Map<String, Object> fetchSemesterResults(int examMonthYearId, String pin, int schemeId, int semYearId, int studentTypeId) {
        int resolvedType = studentTypeId > 0 ? studentTypeId : 1;
        String key = buildSemesterKey(examMonthYearId, pin, schemeId, semYearId, resolvedType);
        if (snapshotService == null) {
            return sbtetClient.getSemesterResults(examMonthYearId, pin, schemeId, semYearId, resolvedType);
        }
        return snapshotService.executeMap(
                SNAPSHOT_SEMESTER_RESULTS,
                key,
                () -> sbtetClient.getSemesterResults(examMonthYearId, pin, schemeId, semYearId, resolvedType),
                this::hasMeaningfulReport,
                false,
                null
        );
    }

    /**
     * Persistent snapshot-backed Consolidated Results fetch with DiplomaSubjectProgress fallback.
     */
    public Map<String, Object> fetchConsolidatedResults(String pin) {
        String key = SbtetSnapshotService.normalizeKeyPart(pin);
        if (snapshotService == null) {
            return sbtetClient.getConsolidatedResults(pin);
        }
        return snapshotService.executeMap(
                SNAPSHOT_CONSOLIDATED_RESULTS,
                key,
                () -> sbtetClient.getConsolidatedResults(pin),
                this::hasMeaningfulConsolidatedResult,
                false,
                () -> buildConsolidatedFallbackFromDb(pin)
        );
    }

    /**
     * Persistent snapshot-backed Attendance Report fetch with Attendance table fallback.
     */
    public Map<String, Object> getStudentAttendanceReport(String pin) {
        String key = SbtetSnapshotService.normalizeKeyPart(pin);
        if (snapshotService == null) {
            return sbtetClient.getAttendanceReport(pin);
        }
        return snapshotService.executeMap(
                SNAPSHOT_ATTENDANCE_REPORT,
                key,
                () -> sbtetClient.getAttendanceReport(pin),
                this::hasMeaningfulAttendanceReport,
                false,
                () -> buildAttendanceFallbackFromDb(pin)
        );
    }

    /**
     * Persistent snapshot-backed Mid Results fetch.
     */
    public Map<String, Object> fetchMidResults(int examTypeId, String pin, int schemeId, int semYearId) {
        String key = examTypeId + ":" + schemeId + ":" + semYearId + ":" + SbtetSnapshotService.normalizeKeyPart(pin);
        if (snapshotService == null) {
            return sbtetClient.getMidResults(examTypeId, pin, schemeId, semYearId);
        }
        return snapshotService.executeMap(
                SNAPSHOT_MID_RESULTS,
                key,
                () -> sbtetClient.getMidResults(examTypeId, pin, schemeId, semYearId),
                this::hasMeaningfulReport,
                false,
                null
        );
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'schemes'")
    @Transactional(readOnly = true)
    public List<SbtetScheme> getActiveSchemes() {
        return schemeRepository.findByActiveTrue();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'examTypes'")
    @Transactional(readOnly = true)
    public List<SbtetExamType> getActiveExamTypes() {
        return examTypeRepository.findByActiveTrue();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'semesters'")
    @Transactional(readOnly = true)
    public List<SbtetSemester> getActiveSemesters() {
        return semesterRepository.findByActiveTrueOrderBySequenceIdAsc();
    }

    @Cacheable(cacheNames = CacheConfig.SBTET_DISCOVERY_CACHE, key = "'examMonthYears'")
    @Transactional(readOnly = true)
    public List<SbtetExamMonthYear> getExamMonthYears() {
        return examMonthYearRepository.findByActiveTrueOrderBySbtetIdDesc();
    }

    public JsonNode getLiveSchemeDiscovery() {
        return fetchDiscoveryWithFallback(
                "liveSchemes",
                SNAPSHOT_LIVE_SCHEMES,
                sbtetClient::getSchemeDiscovery,
                this::buildSchemeDiscoveryFallback
        );
    }

    public JsonNode getLiveExamTypeDiscovery() {
        return fetchDiscoveryWithFallback(
                "liveExamTypes",
                SNAPSHOT_LIVE_EXAM_TYPES,
                sbtetClient::getExamTypeDiscovery,
                this::buildExamTypeDiscoveryFallback
        );
    }

    public JsonNode getWebsiteVisitorCount() {
        return fetchDiscoveryWithFallback(
                "visitorCount",
                SNAPSHOT_VISITOR_COUNT,
                sbtetClient::getWebsiteVisitorCount,
                () -> {
                    ObjectNode root = mapper().createObjectNode();
                    ArrayNode table = mapper().createArrayNode();
                    ObjectNode row = mapper().createObjectNode();
                    row.put("WebsiteVisitedCount", 1468953);
                    table.add(row);
                    root.set("Table", table);
                    return root;
                }
        );
    }

    public JsonNode getStudentServicesCounts() {
        return fetchDiscoveryWithFallback(
                "serviceCounts",
                SNAPSHOT_SERVICE_COUNTS,
                sbtetClient::getStudentServicesCounts,
                () -> {
                    ObjectNode root = mapper().createObjectNode();
                    ArrayNode table = mapper().createArrayNode();
                    ObjectNode row = mapper().createObjectNode();
                    row.put("DDCCount", 31);
                    row.put("DMMCount", 6248);
                    row.put("MigrationCount", 2116);
                    row.put("InterimCount", 42352);
                    row.put("TranscriptsCount", 4321);
                    row.put("NameCorrectionCount", 2429);
                    row.put("BonafiedCount", 12809);
                    row.put("TransferCount", 59953);
                    table.add(row);
                    root.set("Table", table);
                    return root;
                }
        );
    }

    public static String buildSemesterKey(int examMonthYearId, String pin, int schemeId, int semYearId, int studentTypeId) {
        return examMonthYearId + ":" + schemeId + ":" + semYearId + ":" + studentTypeId + ":" + SbtetSnapshotService.normalizeKeyPart(pin);
    }

    private JsonNode fetchDiscoveryWithFallback(
            String cacheKey,
            String endpointKey,
            java.util.function.Supplier<JsonNode> liveCall,
            java.util.function.Supplier<JsonNode> fallbackBuilder
    ) {
        Cache cache = cacheManager != null ? cacheManager.getCache(CacheConfig.SBTET_DISCOVERY_CACHE) : null;
        if (cache != null) {
            JsonNode cached = cache.get(cacheKey, JsonNode.class);
            if (cached != null && isNonEmptyNode(cached)) {
                return cached;
            }
        }
        if (snapshotService == null) {
            try {
                JsonNode live = liveCall.get();
                if (live != null && isNonEmptyNode(live)) {
                    if (cache != null) cache.put(cacheKey, live);
                    return live;
                }
            } catch (RuntimeException ex) {
                JsonNode fallback = fallbackBuilder != null ? fallbackBuilder.get() : null;
                if (fallback != null) return fallback;
                throw ex;
            }
            return fallbackBuilder != null ? fallbackBuilder.get() : null;
        }

        JsonNode resolved = snapshotService.executeJsonNode(
                endpointKey,
                "default",
                liveCall,
                this::isNonEmptyNode,
                true,
                fallbackBuilder
        );
        // Only cache in Caffeine if live succeeded or fallback produced valid structure cleanly
        if (resolved != null && cache != null && isNonEmptyNode(resolved)
                && snapshotService.loadJsonNode(endpointKey, "default").isPresent()) {
            cache.put(cacheKey, resolved);
        }
        return resolved;
    }

    private boolean isNonEmptyNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return false;
        if (node.isArray()) return !node.isEmpty();
        if (node.isObject()) return node.size() > 0;
        return !node.asText("").isBlank();
    }

    private boolean hasMeaningfulReport(Map<String, Object> result) {
        if (result == null) return false;
        Object report = result.get("studentWiseReport");
        if (report instanceof Collection<?> col && !col.isEmpty()) return true;
        if (report instanceof JsonNode node && node.isArray() && !node.isEmpty()) return true;
        Object info = result.get("studentInfo");
        if (info instanceof Map<?, ?> map && !map.isEmpty()) return true;
        return info instanceof JsonNode node && ((node.isObject() && node.size() > 0) || (node.isArray() && !node.isEmpty()));
    }

    private boolean hasMeaningfulConsolidatedResult(Map<String, Object> result) {
        if (result == null) return false;
        Object reportList = result.get("reportList");
        if (reportList instanceof Collection<?> col && !col.isEmpty()) return true;
        Object info = result.get("studentInfo");
        return info instanceof Map<?, ?> map && !map.isEmpty();
    }

    private boolean hasMeaningfulAttendanceReport(Map<String, Object> result) {
        if (result == null) return false;
        Object summary = result.get("summary");
        if (summary != null && (!(summary instanceof JsonNode n) || !n.isMissingNode())) return true;
        Object daily = result.get("dailyRecords");
        return daily instanceof JsonNode n && n.isArray() && !n.isEmpty();
    }

    private Map<String, Object> buildConsolidatedFallbackFromDb(String pin) {
        if (studentRepository == null || diplomaProgressRepository == null || pin == null || pin.isBlank()) {
            return null;
        }
        String normalizedPin = SbtetSnapshotService.normalizeKeyPart(pin);
        Optional<Student> studentOpt = studentRepository.findByPin(normalizedPin);
        if (studentOpt.isEmpty()) {
            return null;
        }
        Student student = studentOpt.get();
        List<DiplomaSubjectProgress> rows =
                diplomaProgressRepository.findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(student.getId());
        if (rows == null || rows.isEmpty()) {
            return null;
        }

        Map<String, String> studentInfo = new HashMap<>();
        studentInfo.put("name", safeStr(student.getFullName()));
        studentInfo.put("pin", safeStr(student.getPin()));
        studentInfo.put("branch", student.getBranch() != null ? safeStr(student.getBranch().getCode()) : "");
        studentInfo.put("scheme", safeStr(student.getSchemeCode()));
        studentInfo.put("centerCode", student.getCollege() != null ? safeStr(student.getCollege().getCode()) : "");
        studentInfo.put("centerName", student.getCollege() != null ? safeStr(student.getCollege().getName()) : "");

        double totalMaxCredits = 0.0;
        double totalCreditsGained = 0.0;
        double totalPoints = 0.0;
        List<Map<String, Object>> reportList = new ArrayList<>();
        Map<Integer, List<DiplomaSubjectProgress>> bySem = new LinkedHashMap<>();

        for (DiplomaSubjectProgress r : rows) {
            totalMaxCredits += r.getMaxCredits() != null ? r.getMaxCredits() : 0.0;
            totalCreditsGained += r.getCreditsGained() != null ? r.getCreditsGained() : 0.0;
            double subPoints = (r.getGradePoint() != null ? r.getGradePoint() : 0) * (r.getMaxCredits() != null ? r.getMaxCredits() : 0.0);
            totalPoints += subPoints;

            Map<String, Object> sub = new HashMap<>();
            sub.put("subjectCode", safeStr(r.getSubjectCode()));
            sub.put("subjectName", safeStr(r.getSubjectName()));
            sub.put("semester", safeStr(r.getSemesterLabel()));
            sub.put("semId", r.getSemId() != null ? r.getSemId() : 0);
            sub.put("grade", safeStr(r.getHybridGrade()));
            sub.put("gradePoint", r.getGradePoint() != null ? r.getGradePoint() : 0);
            sub.put("subjectTotal", parseIntSafe(r.getSubjectTotal()));
            sub.put("result", "PASSED".equals(r.getLatestStatus()) ? "P" : ("BACKLOG".equals(r.getLatestStatus()) ? "F" : safeStr(r.getLatestStatus())));
            sub.put("creditsGained", r.getCreditsGained() != null ? r.getCreditsGained() : 0.0);
            sub.put("examMonthYear", safeStr(r.getLatestExamMonthYear()));
            sub.put("maxCredits", r.getMaxCredits() != null ? r.getMaxCredits() : 0.0);
            sub.put("mid1Marks", safeStrOr(r.getMid1Marks(), "0"));
            sub.put("mid2Marks", safeStrOr(r.getMid2Marks(), "0"));
            sub.put("internalMarks", safeStrOr(r.getInternalMarks(), "0"));
            sub.put("endExamMarks", safeStrOr(r.getEndExamMarks(), "0"));
            sub.put("totalGradePoints", subPoints);
            sub.put("wholeOrSupply", safeStrOr(r.getWholeOrSupply(), "R"));
            sub.put("subjectOrder", r.getSubjectOrder() != null ? r.getSubjectOrder() : 0);
            reportList.add(sub);

            int semId = r.getSemId() != null ? r.getSemId() : 0;
            bySem.computeIfAbsent(semId, k -> new ArrayList<>()).add(r);
        }

        Map<String, Object> cgpaInfo = new HashMap<>();
        cgpaInfo.put("cgpa", student.getCgpa() != null ? student.getCgpa().doubleValue() : 0.0);
        cgpaInfo.put("totalCredits", totalMaxCredits);
        cgpaInfo.put("creditsGained", totalCreditsGained);
        cgpaInfo.put("totalGainedPoints", totalPoints);

        List<Map<String, Object>> semBreakdown = new ArrayList<>();
        for (Map.Entry<Integer, List<DiplomaSubjectProgress>> e : bySem.entrySet()) {
            List<DiplomaSubjectProgress> semRows = e.getValue();
            double semCredits = semRows.stream().mapToDouble(x -> x.getCreditsGained() != null ? x.getCreditsGained() : 0.0).sum();
            double semMaxCredits = semRows.stream().mapToDouble(x -> x.getMaxCredits() != null ? x.getMaxCredits() : 0.0).sum();
            double semPoints = semRows.stream()
                    .mapToDouble(x -> (x.getGradePoint() != null ? x.getGradePoint() : 0) * (x.getMaxCredits() != null ? x.getMaxCredits() : 0.0))
                    .sum();
            Map<String, Object> semMap = new HashMap<>();
            semMap.put("semId", e.getKey());
            semMap.put("semester", safeStr(semRows.get(0).getSemesterLabel()));
            semMap.put("credits", semCredits);
            semMap.put("totalGradePoints", semPoints);
            semMap.put("sgpa", semMaxCredits > 0 ? String.format(Locale.US, "%.2f", semPoints / semMaxCredits) : "N/A");
            semBreakdown.add(semMap);
        }

        Map<String, Object> out = new HashMap<>();
        out.put("studentInfo", studentInfo);
        out.put("cgpaInfo", cgpaInfo);
        out.put("reportList", reportList);
        out.put("semesterBreakdown", semBreakdown);
        out.put("success", true);
        return out;
    }

    private Map<String, Object> buildAttendanceFallbackFromDb(String pin) {
        if (attendanceRepository == null || pin == null || pin.isBlank()) {
            return null;
        }
        String normalizedPin = SbtetSnapshotService.normalizeKeyPart(pin);
        Optional<Attendance> attOpt = attendanceRepository.findByStudentPin(normalizedPin);
        if (attOpt.isEmpty()) {
            return null;
        }
        Attendance att = attOpt.get();
        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("pin", att.getStudentPin());
        res.put("workingDays", att.getWorkingDays());
        res.put("presentDays", att.getPresentDays());
        res.put("examsPresentDays", att.getExamsPresentDays());
        res.put("absentDays", att.getAbsentDays());
        res.put("examsWorkingDays", att.getExamsWorkingDays());
        res.put("currentStandingPercentage", att.getCurrentStandingPercentage());
        res.put("examEligibilityPercentage", att.getExamEligibilityPercentage());
        res.put("isDetentionRisk", att.getDetentionRisk());
        res.put("attendeeId", att.getAttendeeId());
        res.put("semester", att.getSemester());

        try {
            if (att.getRawSummaryJson() != null) {
                res.put("summary", mapper().readTree(att.getRawSummaryJson()));
            } else if (studentRepository != null) {
                studentRepository.findByPin(normalizedPin).ifPresent(st -> {
                    ObjectNode summary = mapper().createObjectNode();
                    summary.put("Pin", st.getPin());
                    summary.put("Name", safeStr(st.getFullName()));
                    summary.put("AttendeeId", safeStr(att.getAttendeeId()));
                    summary.put("Semester", safeStr(att.getSemester()));
                    if (st.getBranch() != null) summary.put("BranchCode", safeStr(st.getBranch().getCode()));
                    if (st.getCollege() != null) summary.put("CollegeCode", safeStr(st.getCollege().getCode()));
                    res.put("summary", summary);
                });
            }
            if (att.getRawCalendarJson() != null) {
                res.put("dailyRecords", mapper().readTree(att.getRawCalendarJson()));
            }
            if (att.getRawMonthLookupJson() != null) {
                res.put("monthLookup", mapper().readTree(att.getRawMonthLookupJson()));
            }
        } catch (Exception ignored) {}

        return res;
    }

    private JsonNode buildSchemeDiscoveryFallback() {
        List<SbtetScheme> schemes = schemeRepository.findByActiveTrue();
        ArrayNode arr = mapper().createArrayNode();
        for (SbtetScheme s : schemes) {
            ObjectNode row = mapper().createObjectNode();
            row.put("SchemeID", s.getSbtetSchemeId());
            row.put("Scheme", s.getSchemeCode());
            arr.add(row);
        }
        ObjectNode root = mapper().createObjectNode();
        root.set("Table", arr);
        return root;
    }

    private JsonNode buildExamTypeDiscoveryFallback() {
        List<SbtetExamType> types = examTypeRepository.findByActiveTrue();
        ArrayNode arr = mapper().createArrayNode();
        for (SbtetExamType t : types) {
            ObjectNode row = mapper().createObjectNode();
            row.put("ExamTypeID", t.getSbtetExamTypeId());
            row.put("ExamType", t.getExamName());
            arr.add(row);
        }
        ObjectNode root = mapper().createObjectNode();
        root.set("Table", arr);
        return root;
    }

    private ObjectMapper mapper() {
        return objectMapper != null ? objectMapper : new ObjectMapper();
    }

    private static String safeStr(String s) {
        return s != null ? s : "";
    }

    private static String safeStrOr(String s, String fallback) {
        return (s != null && !s.isBlank()) ? s : fallback;
    }

    private static int parseIntSafe(String s) {
        if (s == null || s.isBlank()) return 0;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
