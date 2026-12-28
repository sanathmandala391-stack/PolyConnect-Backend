package com.polyconnect.service;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.entity.CircularIntelligenceLog;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.CircularIntelligenceLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class SbtetCircularService {

    private static final Logger log = LoggerFactory.getLogger(SbtetCircularService.class);
    private static final long CACHE_TTL_SECONDS = 5 * 60; // 5 minutes
    private static final long FAILURE_COOLDOWN_SECONDS = 2 * 60; // 2 minutes back-off when fallback snapshot exists
    private static final String SNAPSHOT_ENDPOINT = "CIRCULARS";
    private static final String SNAPSHOT_KEY = "active";

    private final SbtetClient sbtetClient;
    private final SbtetSnapshotService snapshotService;
    private final CircularIntelligenceLogRepository circularIntelligenceLogRepository;
    private final ObjectMapper objectMapper;
    private final AtomicReference<CachedCirculars> cache = new AtomicReference<>();

    public SbtetCircularService(SbtetClient sbtetClient) {
        this(sbtetClient, null, null, new ObjectMapper());
    }

    @Autowired
    public SbtetCircularService(
            SbtetClient sbtetClient,
            @Autowired(required = false) SbtetSnapshotService snapshotService,
            @Autowired(required = false) CircularIntelligenceLogRepository circularIntelligenceLogRepository,
            ObjectMapper objectMapper
    ) {
        this.sbtetClient = sbtetClient;
        this.snapshotService = snapshotService;
        this.circularIntelligenceLogRepository = circularIntelligenceLogRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    public JsonNode getActiveCirculars() {
        return getActiveCirculars(false);
    }

    public JsonNode getActiveCirculars(boolean forceRefresh) {
        CachedCirculars cached = cache.get();
        if (!forceRefresh && cached != null && Instant.now().isBefore(cached.expiresAt())
                && cached.data() != null && cached.data().isArray() && !cached.data().isEmpty()) {
            return cached.data();
        }

        RuntimeException upstreamFailure = null;
        try {
            JsonNode fresh = sbtetClient.getActiveCirculars();
            if (fresh != null && fresh.isArray() && !fresh.isEmpty()) {
                if (snapshotService != null) {
                    snapshotService.saveValue(SNAPSHOT_ENDPOINT, SNAPSHOT_KEY, fresh);
                }
                cache.set(new CachedCirculars(fresh, Instant.now().plusSeconds(CACHE_TTL_SECONDS)));
                return fresh;
            }
        } catch (RuntimeException ex) {
            upstreamFailure = ex;
            log.warn("SBTET circulars fetch failed ({}); serving stored snapshot.", ex.getMessage());
        }

        if (cached != null && cached.data() != null && cached.data().isArray() && !cached.data().isEmpty()) {
            cache.set(new CachedCirculars(cached.data(), Instant.now().plusSeconds(FAILURE_COOLDOWN_SECONDS)));
            return cached.data();
        }

        if (snapshotService != null) {
            Optional<JsonNode> stored = snapshotService.loadJsonNode(SNAPSHOT_ENDPOINT, SNAPSHOT_KEY);
            if (stored.isPresent() && stored.get().isArray() && !stored.get().isEmpty()) {
                JsonNode fallbackData = stored.get();
                cache.set(new CachedCirculars(fallbackData, Instant.now().plusSeconds(FAILURE_COOLDOWN_SECONDS)));
                return fallbackData;
            }
        }

        JsonNode fromLogs = buildFallbackFromCircularLogs();
        if (fromLogs != null && !fromLogs.isEmpty()) {
            return fromLogs;
        }

        if (upstreamFailure != null) {
            throw upstreamFailure;
        }
        return objectMapper.createArrayNode();
    }

    private JsonNode buildFallbackFromCircularLogs() {
        if (circularIntelligenceLogRepository == null) {
            return null;
        }
        List<CircularIntelligenceLog> logs =
                circularIntelligenceLogRepository.findAllByOrderByProcessedAtDesc(PageRequest.of(0, 60));
        if (logs == null || logs.isEmpty()) {
            return null;
        }
        ArrayNode arr = objectMapper.createArrayNode();
        for (CircularIntelligenceLog item : logs) {
            ObjectNode row = objectMapper.createObjectNode();
            String title = item.getTitle() != null ? item.getTitle() : "";
            if (item.getId() != null) {
                row.put("ID", item.getId());
            }
            row.put("Title", title);
            row.put("Notification", title);
            row.put("CircularType", item.getCircularType() != null ? item.getCircularType() : "Notification");
            row.put("NotificationDate", item.getNotificationDate() != null ? item.getNotificationDate() : "");
            row.put("Url", item.getPdfUrl() != null ? item.getPdfUrl() : "");
            row.put("timeStamp", item.getProcessedAt() != null ? item.getProcessedAt().toString() : "");
            arr.add(row);
        }
        return arr;
    }

    private record CachedCirculars(JsonNode data, Instant expiresAt) {}
}
