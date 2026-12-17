package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.SbtetExamMonthYear;
import com.polyconnect.exception.GlobalExceptionHandler;
import com.polyconnect.exception.SbtetServiceException;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.SbtetExamMonthYearRepository;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SbtetFeeServiceAndExceptionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void globalExceptionHandlerPreservesContextualSbtetErrorMessage() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Map<String, Object>> feeResp = handler.handleSbtetException(
                new SbtetServiceException("SBTET challan number service is temporarily unavailable.")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, feeResp.getStatusCode());
        assertEquals(false, feeResp.getBody().get("success"));
        assertEquals("SBTET challan number service is temporarily unavailable.", feeResp.getBody().get("message"));

        ResponseEntity<Map<String, Object>> blankResp = handler.handleSbtetException(
                new SbtetServiceException("   ")
        );
        assertEquals("SBTET service is temporarily unavailable.", blankResp.getBody().get("message"));
    }

    @Test
    void getExamMonthYearFallsBackToDatabaseWithoutPoisoningLiveCache() {
        SbtetClient sbtetClient = mock(SbtetClient.class);
        SbtetExamMonthYearRepository repo = mock(SbtetExamMonthYearRepository.class);
        CacheConfig cacheConfig = new CacheConfig();
        CacheManager cacheManager = cacheConfig.cacheManager();
        ((SimpleCacheManager) cacheManager).afterPropertiesSet();

        when(sbtetClient.getExamMonthYear(1))
                .thenThrow(new SbtetServiceException("SBTET exam month/year service is temporarily unavailable."));
        when(repo.findByActiveTrueOrderBySbtetIdDesc()).thenReturn(List.of(
                new SbtetExamMonthYear(103, "OCT-2026", true),
                new SbtetExamMonthYear(102, "SEP-2026", true)
        ));

        SbtetFeeService service = new SbtetFeeService(sbtetClient, repo, mapper, cacheManager);

        JsonNode fallbackResult = service.getExamMonthYear("Regular");
        assertTrue(fallbackResult.path("Table1").isArray());
        assertEquals(2, fallbackResult.path("Table1").size());
        assertEquals(103, fallbackResult.path("Table1").get(0).path("Id").asInt());
        assertEquals("OCT-2026", fallbackResult.path("Table1").get(0).path("ExamYearMonth").asText());

        // Fallback must NOT be cached so the next request retries live SBTET
        assertNull(cacheManager.getCache(CacheConfig.SBTET_DISCOVERY_CACHE).get("fee_months_regular"));

        // When live SBTET recovers, it serves and caches the live payload
        ObjectNode livePayload = mapper.createObjectNode();
        ArrayNode liveTable = mapper.createArrayNode();
        ObjectNode liveRow = mapper.createObjectNode();
        liveRow.put("Id", 104);
        liveRow.put("ExamYearMonth", "DEC-2026");
        liveTable.add(liveRow);
        livePayload.set("Table1", liveTable);

        reset(sbtetClient);
        when(sbtetClient.getExamMonthYear(1)).thenReturn(livePayload);

        JsonNode live1 = service.getExamMonthYear("Regular");
        JsonNode live2 = service.getExamMonthYear("Regular");
        assertEquals(104, live1.path("Table1").get(0).path("Id").asInt());
        assertEquals("DEC-2026", live2.path("Table1").get(0).path("ExamYearMonth").asText());
        verify(sbtetClient, times(1)).getExamMonthYear(1);
    }

    @Test
    void getExamMonthYearRethrowsWhenBothLiveSbtetAndDbAreUnavailable() {
        SbtetClient sbtetClient = mock(SbtetClient.class);
        SbtetExamMonthYearRepository repo = mock(SbtetExamMonthYearRepository.class);

        when(sbtetClient.getExamMonthYear(2))
                .thenThrow(new SbtetServiceException("SBTET exam month/year service is temporarily unavailable."));
        when(repo.findByActiveTrueOrderBySbtetIdDesc()).thenReturn(List.of());

        SbtetFeeService service = new SbtetFeeService(sbtetClient, repo, mapper, null);
        SbtetServiceException ex = assertThrows(SbtetServiceException.class, () -> service.getExamMonthYear("Backlog"));
        assertEquals("SBTET exam month/year service is temporarily unavailable.", ex.getMessage());
    }
}
