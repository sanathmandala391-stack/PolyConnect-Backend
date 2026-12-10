package com.polyconnect.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.polyconnect.dto.OneAlertDtos.OneAlertDispatchSummary;
import com.polyconnect.entity.CircularIntelligenceLog;
import com.polyconnect.integration.ai.AiDoubtSolverClient;
import com.polyconnect.repository.CircularIntelligenceLogRepository;
import com.polyconnect.repository.StudentReminderRepository;
import com.polyconnect.repository.StudentRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class CircularIntelligenceServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void extractsDeadlineDatesInStandardIsoFormat() {
        assertEquals("2026-12-22", CircularIntelligenceService.extractDeadlineDate(
                "Last date for payment of examination fee without fine is 22-12-2026."
        ));
        assertEquals("2027-01-05", CircularIntelligenceService.extractDeadlineDate(
                "Timetable starts w.e.f 05/01/2027 across all polytechnics."
        ));
        assertNull(CircularIntelligenceService.extractDeadlineDate("General holiday notice without date."));
    }

    @Test
    void stopsWalkingPastSeenCircularsAndNeverEmailsOldHistoricalPdfs() {
        SbtetCircularService sbtetCircularService = mock(SbtetCircularService.class);
        CircularIntelligenceLogRepository logRepository = mock(CircularIntelligenceLogRepository.class);
        AiDoubtSolverClient aiClient = mock(AiDoubtSolverClient.class);
        OneAlertService oneAlertService = mock(OneAlertService.class);
        StudentRepository studentRepository = mock(StudentRepository.class);
        StudentReminderRepository reminderRepository = mock(StudentReminderRepository.class);

        String todayStr = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString() + "T00:00:00";

        ArrayNode table = mapper.createArrayNode();
        table.add(circular("2083", "Brand New Circular", todayStr, "Academic"));
        table.add(circular("2082", "Seen Circular 1", todayStr, "Academic"));
        table.add(circular("2081", "Seen Circular 2", todayStr, "Academic"));
        table.add(circular("2080", "Seen Circular 3", todayStr, "Academic"));
        table.add(circular("2030", "Old July 2026 Circular", "2026-07-20T00:00:00", "Pre-Examination"));

        when(sbtetCircularService.getActiveCirculars()).thenReturn(table);
        when(logRepository.count()).thenReturn(47L);
        // 2083 and 2030 are not in DB; 2082, 2081, 2080 are already logged
        when(logRepository.existsByCircularUid(anyString())).thenReturn(false, true, true, true, false);
        when(aiClient.summarizeCircular(anyString(), anyString(), anyString())).thenReturn("Concise summary");
        when(oneAlertService.dispatchTargeted(any(), any())).thenReturn(new OneAlertDispatchSummary(9, 9, 9, 0, 0));

        CircularIntelligenceService service = new CircularIntelligenceService(
                sbtetCircularService, logRepository, aiClient, oneAlertService, studentRepository, reminderRepository
        );

        Map<String, Object> result = service.scanAndSummarizeNewCirculars(true);

        assertEquals(1, result.get("processed"));
        assertEquals(9, result.get("emailed"));
        verify(oneAlertService, times(1)).dispatchTargeted(any(), any());
        verify(logRepository, times(1)).save(any(CircularIntelligenceLog.class));
    }

    @Test
    void doesNotEmailOnInitialBaselineSeedOrForOldDates() {
        SbtetCircularService sbtetCircularService = mock(SbtetCircularService.class);
        CircularIntelligenceLogRepository logRepository = mock(CircularIntelligenceLogRepository.class);
        AiDoubtSolverClient aiClient = mock(AiDoubtSolverClient.class);
        OneAlertService oneAlertService = mock(OneAlertService.class);
        StudentRepository studentRepository = mock(StudentRepository.class);
        StudentReminderRepository reminderRepository = mock(StudentReminderRepository.class);

        ArrayNode table = mapper.createArrayNode();
        table.add(circular("2030", "Old July 2026 Circular", "2026-07-20T00:00:00", "Pre-Examination"));

        when(sbtetCircularService.getActiveCirculars()).thenReturn(table);
        when(logRepository.count()).thenReturn(0L);
        when(logRepository.existsByCircularUid(anyString())).thenReturn(false);
        when(aiClient.summarizeCircular(anyString(), anyString(), anyString())).thenReturn("Summary");

        CircularIntelligenceService service = new CircularIntelligenceService(
                sbtetCircularService, logRepository, aiClient, oneAlertService, studentRepository, reminderRepository
        );

        Map<String, Object> result = service.scanAndSummarizeNewCirculars(true);
        assertEquals(1, result.get("processed"));
        assertEquals(0, result.get("emailed"));
        verify(oneAlertService, never()).dispatchTargeted(any(), any());

        assertFalse(CircularIntelligenceService.isRecentForBroadcast("2026-07-20T00:00:00", LocalDate.of(2026, 12, 10)));
        assertTrue(CircularIntelligenceService.isRecentForBroadcast("2026-12-08T00:00:00", LocalDate.of(2026, 12, 10)));
    }

    private ObjectNode circular(String id, String title, String date, String type) {
        ObjectNode node = mapper.createObjectNode();
        node.put("ID", id);
        node.put("Title", title);
        node.put("NotificationDate", date);
        node.put("CircularType", type);
        node.put("Url", "");
        return node;
    }
}
