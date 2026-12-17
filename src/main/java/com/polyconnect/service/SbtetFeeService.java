package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.SbtetExamMonthYear;
import com.polyconnect.exception.SbtetServiceException;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.SbtetExamMonthYearRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class SbtetFeeService {

    private static final Logger log = LoggerFactory.getLogger(SbtetFeeService.class);
    private static final String SNAPSHOT_FEE_MONTHS = "FEE_MONTHS";
    private static final String SNAPSHOT_FEE_CHALLANS = "FEE_CHALLANS";
    private static final String SNAPSHOT_FEE_CHALLAN_DETAILS = "FEE_CHALLAN_DETAILS";

    private final SbtetClient sbtetClient;
    private final SbtetExamMonthYearRepository examMonthYearRepository;
    private final ObjectMapper objectMapper;
    private final CacheManager cacheManager;

    @Autowired(required = false)
    private SbtetSnapshotService snapshotService;

    public SbtetFeeService(SbtetClient sbtetClient) {
        this(sbtetClient, null, new ObjectMapper(), null);
    }

    @Autowired
    public SbtetFeeService(
            SbtetClient sbtetClient,
            SbtetExamMonthYearRepository examMonthYearRepository,
            ObjectMapper objectMapper,
            CacheManager cacheManager
    ) {
        this.sbtetClient = sbtetClient;
        this.examMonthYearRepository = examMonthYearRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.cacheManager = cacheManager;
    }

    /** Optional hook for unit tests verifying persistent snapshot integration. */
    public void setSnapshotService(SbtetSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    /**
     * Fetches active Exam Month/Year options from SBTET (caching live responses and persisting DB snapshots),
     * falling back to stored DB snapshots / seeded sessions whenever SBTET is unavailable.
     */
    public JsonNode getExamMonthYear(String feeType) {
        String normalizedType = (feeType != null && !feeType.isBlank()) ? feeType.trim().toLowerCase() : "regular";
        String cacheKey = "fee_months_" + normalizedType;
        Cache cache = cacheManager != null ? cacheManager.getCache(CacheConfig.SBTET_DISCOVERY_CACHE) : null;

        if (cache != null) {
            JsonNode cached = cache.get(cacheKey, JsonNode.class);
            if (cached != null) {
                return cached;
            }
        }

        // Regular = 1, Backlog = 2
        int studentTypeId = "backlog".equals(normalizedType) ? 2 : 1;
        String snapshotKey = String.valueOf(studentTypeId);
        SbtetServiceException upstreamFailure = null;
        try {
            JsonNode liveNode = sbtetClient.getExamMonthYear(studentTypeId);
            if (liveNode != null && liveNode.path("Table1").isArray() && !liveNode.path("Table1").isEmpty()) {
                if (snapshotService != null) {
                    snapshotService.saveValue(SNAPSHOT_FEE_MONTHS, snapshotKey, liveNode);
                }
                syncDiscoveredExamMonths(liveNode.path("Table1"));
                if (cache != null) {
                    cache.put(cacheKey, liveNode);
                }
                return liveNode;
            }
        } catch (SbtetServiceException ex) {
            upstreamFailure = ex;
            log.warn("SBTET live exam-month-year lookup failed ({}); attempting DB fallback.", ex.getMessage());
        }

        if (snapshotService != null) {
            var stored = snapshotService.loadJsonNode(SNAPSHOT_FEE_MONTHS, snapshotKey);
            if (stored.isPresent() && stored.get().path("Table1").isArray() && !stored.get().path("Table1").isEmpty()) {
                return stored.get();
            }
        }

        JsonNode dbFallback = buildDatabaseFallback();
        if (dbFallback != null) {
            return dbFallback;
        }

        if (upstreamFailure != null) {
            throw upstreamFailure;
        }
        throw new SbtetServiceException("SBTET exam month/year service is temporarily unavailable.");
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
            log.debug("Skipped SBTET fee exam-month sync: {}", ex.getMessage());
        }
    }

    private JsonNode buildDatabaseFallback() {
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
            ObjectNode row = objectMapper.createObjectNode();
            row.put("Id", s.getSbtetId());
            row.put("ExamYearMonth", s.getExamYearMonth());
            table1.add(row);
        }

        if (table1.isEmpty()) {
            return null;
        }
        ObjectNode root = objectMapper.createObjectNode();
        root.set("Table1", table1);
        return root;
    }

    public JsonNode getChallanNumbers(int examMonthYearId, String pin) {
        String requestKey = examMonthYearId + ":" + SbtetSnapshotService.normalizeKeyPart(pin);
        if (snapshotService == null) {
            return sbtetClient.getChallanNumbers(examMonthYearId, pin);
        }
        return snapshotService.executeJsonNode(
                SNAPSHOT_FEE_CHALLANS,
                requestKey,
                () -> sbtetClient.getChallanNumbers(examMonthYearId, pin),
                node -> node.path("Table").isArray() && !node.path("Table").isEmpty(),
                false,
                null
        );
    }

    public Map<String, Object> getChallanDetails(String chalanaNo) {
        String requestKey = SbtetSnapshotService.normalizeKeyPart(chalanaNo);
        if (snapshotService == null) {
            return sbtetClient.findChallanDetails(chalanaNo);
        }
        return snapshotService.executeMap(
                SNAPSHOT_FEE_CHALLAN_DETAILS,
                requestKey,
                () -> sbtetClient.findChallanDetails(chalanaNo),
                map -> map.containsKey("receiptDetails") || map.containsKey("pinDetails"),
                false,
                null
        );
    }
}
