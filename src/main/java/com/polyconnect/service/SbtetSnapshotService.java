package com.polyconnect.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.entity.SbtetApiSnapshot;
import com.polyconnect.repository.SbtetApiSnapshotRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Persistent write-through snapshot store for external SBTET responses.
 * Always executes HTTP calls outside any database transaction and falls back
 * transparently to the last stored snapshot whenever SBTET is unreachable.
 */
@Service
public class SbtetSnapshotService {

    private static final Logger log = LoggerFactory.getLogger(SbtetSnapshotService.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final SbtetApiSnapshotRepository snapshotRepository;
    private final ObjectMapper objectMapper;

    public SbtetSnapshotService(SbtetApiSnapshotRepository snapshotRepository, ObjectMapper objectMapper) {
        this.snapshotRepository = snapshotRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    public static String normalizeKeyPart(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase();
    }

    public static String normalizeKeyRaw(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /**
     * Executes a live SBTET fetch returning JsonNode, persisting valid payloads and falling
     * back to the stored DB snapshot (or secondaryFallback) when SBTET is down.
     */
    public JsonNode executeJsonNode(
            String endpointKey,
            String requestKey,
            Supplier<JsonNode> liveSupplier,
            Predicate<JsonNode> shouldPersist,
            boolean fallbackOnUnusableLive,
            Supplier<JsonNode> secondaryFallback
    ) {
        return executeWithSnapshot(
                endpointKey,
                requestKey,
                liveSupplier,
                shouldPersist,
                fallbackOnUnusableLive,
                json -> parseJsonNode(json),
                secondaryFallback
        );
    }

    /**
     * Executes a live SBTET fetch returning Map<String, Object>, persisting valid payloads and
     * falling back to the stored DB snapshot (or secondaryFallback) when SBTET is down.
     */
    public Map<String, Object> executeMap(
            String endpointKey,
            String requestKey,
            Supplier<Map<String, Object>> liveSupplier,
            Predicate<Map<String, Object>> shouldPersist,
            boolean fallbackOnUnusableLive,
            Supplier<Map<String, Object>> secondaryFallback
    ) {
        return executeWithSnapshot(
                endpointKey,
                requestKey,
                liveSupplier,
                shouldPersist,
                fallbackOnUnusableLive,
                json -> objectMapper.readValue(json, MAP_TYPE),
                secondaryFallback
        );
    }

    public <T> T executeWithSnapshot(
            String endpointKey,
            String requestKey,
            Supplier<T> liveSupplier,
            Predicate<T> shouldPersist,
            boolean fallbackOnUnusableLive,
            TypeReference<T> typeRef,
            Supplier<T> secondaryFallback
    ) {
        return executeWithSnapshot(
                endpointKey,
                requestKey,
                liveSupplier,
                shouldPersist,
                fallbackOnUnusableLive,
                json -> objectMapper.readValue(json, typeRef),
                secondaryFallback
        );
    }

    private <T> T executeWithSnapshot(
            String endpointKey,
            String requestKey,
            Supplier<T> liveSupplier,
            Predicate<T> shouldPersist,
            boolean fallbackOnUnusableLive,
            JsonDeserializer<T> deserializer,
            Supplier<T> secondaryFallback
    ) {
        RuntimeException upstreamFailure = null;
        T liveResult = null;

        try {
            liveResult = liveSupplier.get();
            boolean persistable = liveResult != null && (shouldPersist == null || shouldPersist.test(liveResult));
            if (persistable) {
                saveValue(endpointKey, requestKey, liveResult);
                return liveResult;
            }
            if (!fallbackOnUnusableLive && liveResult != null) {
                return liveResult;
            }
        } catch (RuntimeException ex) {
            upstreamFailure = ex;
            log.warn("SBTET live call failed for {} [{}]: {}", endpointKey, requestKey, ex.getMessage());
        }

        Optional<T> stored = loadValue(endpointKey, requestKey, deserializer);
        if (stored.isPresent()) {
            log.info("Serving stored SBTET DB snapshot for {} [{}].", endpointKey, requestKey);
            return stored.get();
        }

        if (secondaryFallback != null) {
            try {
                T fallback = secondaryFallback.get();
                if (fallback != null) {
                    log.info("Serving secondary DB fallback for {} [{}].", endpointKey, requestKey);
                    return fallback;
                }
            } catch (Exception ex) {
                log.debug("Secondary DB fallback unavailable for {} [{}]: {}", endpointKey, requestKey, ex.getMessage());
            }
        }

        if (liveResult != null) {
            return liveResult;
        }
        if (upstreamFailure != null) {
            throw upstreamFailure;
        }
        return null;
    }

    public void saveValue(String endpointKey, String requestKey, Object payload) {
        if (payload == null) return;
        try {
            String json = (payload instanceof String s) ? s : objectMapper.writeValueAsString(payload);
            if (json == null || json.isBlank()) return;
            upsertSnapshot(endpointKey, requestKey, json);
        } catch (Exception ex) {
            log.debug("Could not persist SBTET snapshot for {} [{}]: {}", endpointKey, requestKey, ex.getMessage());
        }
    }

    public Optional<JsonNode> loadJsonNode(String endpointKey, String requestKey) {
        return loadValue(endpointKey, requestKey, this::parseJsonNode);
    }

    public Optional<Map<String, Object>> loadMap(String endpointKey, String requestKey) {
        return loadValue(endpointKey, requestKey, json -> objectMapper.readValue(json, MAP_TYPE));
    }

    public <T> Optional<T> loadValue(String endpointKey, String requestKey, TypeReference<T> typeRef) {
        return loadValue(endpointKey, requestKey, json -> objectMapper.readValue(json, typeRef));
    }

    public long countSnapshots() {
        return snapshotRepository.count();
    }

    public long countSnapshotsByEndpoint(String endpointKey) {
        return snapshotRepository.countByEndpointKey(endpointKey);
    }

    private <T> Optional<T> loadValue(String endpointKey, String requestKey, JsonDeserializer<T> deserializer) {
        try {
            Optional<SbtetApiSnapshot> existing = snapshotRepository.findByEndpointKeyAndRequestKey(endpointKey, requestKey);
            if (existing.isEmpty()) {
                return Optional.empty();
            }
            return Optional.ofNullable(deserializer.deserialize(existing.get().getPayloadJson()));
        } catch (Exception ex) {
            log.warn("Failed to deserialize stored SBTET snapshot for {} [{}]: {}", endpointKey, requestKey, ex.getMessage());
            return Optional.empty();
        }
    }

    private void upsertSnapshot(String endpointKey, String requestKey, String payloadJson) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SbtetApiSnapshot entity = snapshotRepository.findByEndpointKeyAndRequestKey(endpointKey, requestKey)
                .orElseGet(() -> new SbtetApiSnapshot(endpointKey, requestKey, payloadJson));
        entity.setPayloadJson(payloadJson);
        entity.setFetchedAt(now);
        entity.setUpdatedAt(now);
        try {
            snapshotRepository.save(entity);
        } catch (DataIntegrityViolationException race) {
            // Concurrent writer inserted the same (endpoint_key, request_key) simultaneously; update cleanly.
            snapshotRepository.findByEndpointKeyAndRequestKey(endpointKey, requestKey).ifPresent(existing -> {
                existing.setPayloadJson(payloadJson);
                existing.setFetchedAt(now);
                existing.setUpdatedAt(now);
                snapshotRepository.save(existing);
            });
        }
    }

    private JsonNode parseJsonNode(String json) throws Exception {
        JsonNode node = objectMapper.readTree(json);
        if (node != null && node.isTextual()) {
            return objectMapper.readTree(node.asText());
        }
        return node;
    }

    @FunctionalInterface
    private interface JsonDeserializer<T> {
        T deserialize(String json) throws Exception;
    }
}
