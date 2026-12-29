//package com.polyconnect.service;
//
//import com.fasterxml.jackson.databind.JsonNode;
//import org.springframework.stereotype.Service;
//import org.springframework.web.client.RestTemplate;
//
//@Service
//public class HallticketService {
//
//    private final RestTemplate restTemplate;
//
//    private static final String EXAM_MONTHS_URL =
//            "https://www.sbtet.telangana.gov.in/api/api/PreExamination/GetExamMonthYearForHallticketandFeepayment?DataTypeId=2&StudentTypeId={studentTypeId}";
//
//    private static final String HALLTICKET_URL =
//            "https://www.sbtet.telangana.gov.in/api/api/PreExamination/GetRegularHallticket?DateOfBirth={dob}&EMYR={emyr}&Pin={pin}&StudentTypeId={studentTypeId}";
//
//    public HallticketService(RestTemplate restTemplate) {
//        this.restTemplate = restTemplate;
//    }
//
//    public JsonNode getExamMonths(int studentTypeId) {
//        return restTemplate.getForObject(EXAM_MONTHS_URL, JsonNode.class, studentTypeId);
//    }
//
//    public JsonNode getHallticket(String pin, String dob, int emyr, int studentTypeId) {
//        return restTemplate.getForObject(
//                HALLTICKET_URL, JsonNode.class, dob, emyr, pin, studentTypeId
//        );
//    }
//}


















package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.SbtetExamMonthYear;
import com.polyconnect.exception.SbtetServiceException;
import com.polyconnect.repository.SbtetExamMonthYearRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class HallticketService {

    private static final Logger log = LoggerFactory.getLogger(HallticketService.class);
    public static final int STUDENT_TYPE_REGULAR = 1;
    public static final int STUDENT_TYPE_SUPPLEMENTARY = 2;
    private static final String SNAPSHOT_MONTHS = "HALLTICKET_MONTHS";
    private static final String SNAPSHOT_VIEW = "HALLTICKET_VIEW";
    private static final long FALLBACK_PIN_SECONDS = 10 * 60;
    private static final String DEFAULT_PRIMARY_BASE_URL = "https://www.sbtet.telangana.gov.in/api/api";
    private static final String DEFAULT_FALLBACK_BASE_URL = "https://polyconnect-two.vercel.app/api/sbtet-relay";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final SbtetSnapshotService snapshotService;
    private final SbtetExamMonthYearRepository examMonthYearRepository;
    private final CacheManager cacheManager;
    private final String primaryBaseUrl;
    private final String fallbackBaseUrl;
    private volatile Instant preferFallbackUntil = Instant.EPOCH;

    private static final String EXAM_MONTHS_PATH =
            "/PreExamination/GetExamMonthYearForHallticketandFeepayment?DataTypeId=2&StudentTypeId={studentTypeId}";

    private static final String REGULAR_HALLTICKET_PATH =
            "/PreExamination/GetRegularHallticket?DateOfBirth={dob}&EMYR={emyr}&Pin={pin}&StudentTypeId={studentTypeId}";

    private static final String BACKLOG_HALLTICKET_PATH =
            "/PreExamination/GetBacklogHallticket?DateOfBirth={dob}&Exammonthyearid={emyr}&Pin={pin}&StudentTypeId={studentTypeId}";

    public HallticketService(RestTemplate restTemplate, ObjectMapper objectMapper) {
        this(restTemplate, objectMapper, null, null, null, DEFAULT_PRIMARY_BASE_URL, "");
    }

    public HallticketService(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            SbtetSnapshotService snapshotService,
            SbtetExamMonthYearRepository examMonthYearRepository,
            CacheManager cacheManager
    ) {
        this(restTemplate, objectMapper, snapshotService, examMonthYearRepository, cacheManager, DEFAULT_PRIMARY_BASE_URL, "");
    }

    @Autowired
    public HallticketService(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            @Autowired(required = false) SbtetSnapshotService snapshotService,
            @Autowired(required = false) SbtetExamMonthYearRepository examMonthYearRepository,
            @Autowired(required = false) CacheManager cacheManager,
            @Value("${polyconnect.sbtet.base-url:https://www.sbtet.telangana.gov.in/api/api}") String primaryBaseUrl,
            @Value("${polyconnect.sbtet.fallback-base-url:https://polyconnect-two.vercel.app/api/sbtet-relay}") String fallbackBaseUrl
    ) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.snapshotService = snapshotService;
        this.examMonthYearRepository = examMonthYearRepository;
        this.cacheManager = cacheManager;
        String normalizedPrimary = (primaryBaseUrl != null && !primaryBaseUrl.isBlank())
                ? primaryBaseUrl.trim().replaceAll("/+$", "")
                : DEFAULT_PRIMARY_BASE_URL;
        String normalizedFallback = (fallbackBaseUrl != null && !fallbackBaseUrl.isBlank())
                ? fallbackBaseUrl.trim().replaceAll("/+$", "")
                : "";
        this.primaryBaseUrl = normalizedPrimary;
        this.fallbackBaseUrl = (!normalizedFallback.isEmpty() && !normalizedFallback.equalsIgnoreCase(normalizedPrimary))
                ? normalizedFallback
                : "";
    }

    private String fetchStringWithFallback(String relativePath, String failureMessage, Object... uriVars) {
        boolean hasFallback = !fallbackBaseUrl.isEmpty();
        boolean fallbackPreferred = hasFallback && Instant.now().isBefore(preferFallbackUntil);
        String firstBase = fallbackPreferred ? fallbackBaseUrl : primaryBaseUrl;
        String secondBase = fallbackPreferred ? primaryBaseUrl : (hasFallback ? fallbackBaseUrl : null);

        RestClientException firstError = null;
        try {
            String raw = restTemplate.getForObject(firstBase + relativePath, String.class, uriVars);
            if (raw != null && !raw.isBlank()) {
                return raw;
            }
        } catch (RestClientException ex) {
            firstError = ex;
        }

        if (secondBase != null) {
            if (fallbackPreferred) {
                preferFallbackUntil = Instant.EPOCH;
            }
            try {
                String raw = restTemplate.getForObject(secondBase + relativePath, String.class, uriVars);
                if (raw != null && !raw.isBlank()) {
                    if (!fallbackPreferred) {
                        preferFallbackUntil = Instant.now().plusSeconds(FALLBACK_PIN_SECONDS);
                    }
                    return raw;
                }
            } catch (RestClientException ex) {
                if (firstError == null) firstError = ex;
            }
        }

        if (firstError != null) {
            throw new SbtetServiceException(failureMessage);
        }
        throw new SbtetServiceException(failureMessage);
    }

    /**
     * Normalizes raw studentTypeId to SBTET-supported values: 1 (Regular) or 2 (Supplementary/Backlog).
     */
    public static int normalizeStudentTypeId(int studentTypeId) {
        return studentTypeId == STUDENT_TYPE_SUPPLEMENTARY
                ? STUDENT_TYPE_SUPPLEMENTARY
                : STUDENT_TYPE_REGULAR;
    }

    /**
     * Resolves SBTET studentTypeId from an explicit numeric parameter or examType label.
     */
    public static int resolveStudentTypeId(Integer studentTypeId, String examType) {
        if (studentTypeId != null) {
            return normalizeStudentTypeId(studentTypeId);
        }
        if (examType != null) {
            String normalized = examType.trim().toLowerCase();
            if ("supplementary".equals(normalized) || "backlog".equals(normalized) || "2".equals(normalized)) {
                return STUDENT_TYPE_SUPPLEMENTARY;
            }
        }
        return STUDENT_TYPE_REGULAR;
    }

    public JsonNode getExamMonths(int studentTypeId) {
        int resolvedType = normalizeStudentTypeId(studentTypeId);
        String cacheKey = "hallticket_months_" + resolvedType;
        Cache cache = cacheManager != null ? cacheManager.getCache(CacheConfig.SBTET_DISCOVERY_CACHE) : null;
        if (cache != null) {
            JsonNode cached = cache.get(cacheKey, JsonNode.class);
            if (cached != null && cached.path("Table1").isArray() && !cached.path("Table1").isEmpty()) {
                return cached;
            }
        }

        String requestKey = String.valueOf(resolvedType);
        SbtetServiceException upstreamFailure = null;
        try {
            String rawResponse = fetchStringWithFallback(
                    EXAM_MONTHS_PATH,
                    "SBTET hall ticket exam sessions service is temporarily unavailable.",
                    resolvedType
            );
            JsonNode liveNode = unwrapDoubleEncodedJson(rawResponse);
            if (liveNode != null && liveNode.path("Table1").isArray() && !liveNode.path("Table1").isEmpty()) {
                if (snapshotService != null) {
                    snapshotService.saveValue(SNAPSHOT_MONTHS, requestKey, liveNode);
                }
                syncDiscoveredExamMonths(liveNode.path("Table1"));
                if (cache != null) {
                    cache.put(cacheKey, liveNode);
                }
                return liveNode;
            }
        } catch (SbtetServiceException ex) {
            upstreamFailure = ex;
        } catch (RestClientException ex) {
            upstreamFailure = new SbtetServiceException("SBTET hall ticket exam sessions service is temporarily unavailable.");
        }

        if (upstreamFailure != null) {
            log.warn("SBTET hall ticket months fetch failed ({}); serving DB fallback.", upstreamFailure.getMessage());
        }

        if (snapshotService != null) {
            Optional<JsonNode> stored = snapshotService.loadJsonNode(SNAPSHOT_MONTHS, requestKey);
            if (stored.isPresent() && stored.get().path("Table1").isArray() && !stored.get().path("Table1").isEmpty()) {
                return stored.get();
            }
        }

        JsonNode dbFallback = buildExamMonthDatabaseFallback(resolvedType);
        if (dbFallback != null) {
            return dbFallback;
        }

        if (upstreamFailure != null) {
            throw upstreamFailure;
        }
        throw new SbtetServiceException("SBTET hall ticket exam sessions service is temporarily unavailable.");
    }

    public JsonNode getHallticket(String pin, String dob, int emyr, int studentTypeId) {
        int resolvedType = normalizeStudentTypeId(studentTypeId);
        String targetPath = resolvedType == STUDENT_TYPE_SUPPLEMENTARY
                ? BACKLOG_HALLTICKET_PATH
                : REGULAR_HALLTICKET_PATH;
        String requestKey = resolvedType + ":" + emyr + ":" + SbtetSnapshotService.normalizeKeyPart(pin);

        SbtetServiceException upstreamFailure = null;
        try {
            String rawResponse = fetchStringWithFallback(
                    targetPath,
                    "SBTET hall ticket service is temporarily unavailable.",
                    dob, emyr, pin, resolvedType
            );
            JsonNode liveNode = unwrapDoubleEncodedJson(rawResponse);
            if (liveNode != null && liveNode.path("Table1").isArray() && !liveNode.path("Table1").isEmpty()) {
                if (snapshotService != null) {
                    snapshotService.saveValue(SNAPSHOT_VIEW, requestKey, liveNode);
                }
            }
            return liveNode;
        } catch (SbtetServiceException ex) {
            upstreamFailure = ex;
        } catch (RestClientException ex) {
            upstreamFailure = new SbtetServiceException("SBTET hall ticket service is temporarily unavailable.");
        }

        if (snapshotService != null) {
            Optional<JsonNode> stored = snapshotService.loadJsonNode(SNAPSHOT_VIEW, requestKey);
            if (stored.isPresent()) {
                log.info("Serving stored DB snapshot for hall ticket [{}].", requestKey);
                return stored.get();
            }
        }

        throw upstreamFailure;
    }

    private void syncDiscoveredExamMonths(JsonNode table1) {
        if (examMonthYearRepository == null || table1 == null || !table1.isArray()) {
            return;
        }
        try {
            for (JsonNode row : table1) {
                int sbtetId = row.path("Id").asInt(0);
                String label = row.path("ExamYearMonth").asText("").trim();
                if (sbtetId > 0 && !label.isEmpty() && examMonthYearRepository.findBySbtetId(sbtetId).isEmpty()) {
                    examMonthYearRepository.save(new SbtetExamMonthYear(sbtetId, label, true));
                }
            }
        } catch (Exception ex) {
            log.debug("Skipped hall ticket exam-month upsert: {}", ex.getMessage());
        }
    }

    private JsonNode buildExamMonthDatabaseFallback(int resolvedType) {
        if (examMonthYearRepository == null) {
            return null;
        }
        List<SbtetExamMonthYear> sessions = examMonthYearRepository.findByActiveTrueOrderBySbtetIdDesc();
        if (sessions == null || sessions.isEmpty()) {
            return null;
        }

        ArrayNode table1 = objectMapper.createArrayNode();
        for (SbtetExamMonthYear s : sessions) {
            if (s.getSbtetId() == null || s.getExamYearMonth() == null) continue;
            if (resolvedType == STUDENT_TYPE_REGULAR && s.getExamYearMonth().toUpperCase().contains("SUPPLY")) {
                continue;
            }
            ObjectNode row = objectMapper.createObjectNode();
            row.put("Id", s.getSbtetId());
            row.put("ExamYearMonth", s.getExamYearMonth());
            table1.add(row);
        }

        if (table1.isEmpty()) {
            for (SbtetExamMonthYear s : sessions) {
                if (s.getSbtetId() == null || s.getExamYearMonth() == null) continue;
                ObjectNode row = objectMapper.createObjectNode();
                row.put("Id", s.getSbtetId());
                row.put("ExamYearMonth", s.getExamYearMonth());
                table1.add(row);
            }
        }

        if (table1.isEmpty()) {
            return null;
        }

        ArrayNode statusTable = objectMapper.createArrayNode();
        ObjectNode status = objectMapper.createObjectNode();
        status.put("ResponceCode", "200");
        status.put("ResponceDescription", "Data Sucessfully Pushed.");
        statusTable.add(status);

        ObjectNode root = objectMapper.createObjectNode();
        root.set("Table", statusTable);
        root.set("Table1", table1);
        return root;
    }

    /**
     * SBTET's API sometimes returns the real JSON wrapped as a JSON string literal
     * (i.e. double-encoded). This parses it once to unwrap the outer layer, and
     * again if needed to get the actual JSON object.
     */
    private JsonNode unwrapDoubleEncodedJson(String rawResponse) {
        if (rawResponse == null || rawResponse.isBlank()) {
            throw new SbtetServiceException("SBTET hall ticket service returned an empty response.");
        }
        try {
            JsonNode firstPass = objectMapper.readTree(rawResponse);

            if (firstPass.isTextual()) {
                // Double-encoded: parse the inner string to get the real object
                return objectMapper.readTree(firstPass.asText());
            }

            // Already a proper object — return as-is
            return firstPass;

        } catch (Exception e) {
            throw new SbtetServiceException("Failed to parse SBTET hall ticket response.");
        }
    }
}