package com.polyconnect.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.Attendance;
import com.polyconnect.entity.CircularIntelligenceLog;
import com.polyconnect.entity.DiplomaSubjectProgress;
import com.polyconnect.entity.SbtetApiSnapshot;
import com.polyconnect.entity.Student;
import com.polyconnect.exception.SbtetServiceException;
import com.polyconnect.integration.sbtet.SbtetAttendanceSyncService;
import com.polyconnect.integration.sbtet.SbtetClient;
import com.polyconnect.repository.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SbtetResilienceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private SbtetApiSnapshotRepository inMemorySnapshotRepo() {
        Map<String, SbtetApiSnapshot> store = new ConcurrentHashMap<>();
        SbtetApiSnapshotRepository repo = mock(SbtetApiSnapshotRepository.class);
        when(repo.findByEndpointKeyAndRequestKey(anyString(), anyString())).thenAnswer(inv -> {
            String k = inv.getArgument(0, String.class) + "::" + inv.getArgument(1, String.class);
            return Optional.ofNullable(store.get(k));
        });
        when(repo.save(any(SbtetApiSnapshot.class))).thenAnswer(inv -> {
            SbtetApiSnapshot s = inv.getArgument(0, SbtetApiSnapshot.class);
            store.put(s.getEndpointKey() + "::" + s.getRequestKey(), s);
            return s;
        });
        when(repo.count()).thenAnswer(inv -> (long) store.size());
        return repo;
    }

    @Test
    void circularsAndVisitorCountsServeStoredSnapshotWhenSbtetIsDown() throws Exception {
        SbtetApiSnapshotRepository snapshotRepo = inMemorySnapshotRepo();
        SbtetSnapshotService snapshotService = new SbtetSnapshotService(snapshotRepo, mapper);

        SbtetClient sbtetClient = mock(SbtetClient.class);
        JsonNode liveCirculars = mapper.readTree("[{\"Notification\":\"DEC-2026 Exam Fee\"}]");
        when(sbtetClient.getActiveCirculars()).thenReturn(liveCirculars);

        SbtetCircularService circularService = new SbtetCircularService(sbtetClient, snapshotService, null, mapper);
        assertEquals("DEC-2026 Exam Fee", circularService.getActiveCirculars().get(0).path("Notification").asText());

        // Simulate fresh service instance (cold restart) while SBTET is completely down
        reset(sbtetClient);
        when(sbtetClient.getActiveCirculars()).thenThrow(new SbtetServiceException("SBTET circulars service is temporarily unavailable."));
        SbtetCircularService restartedService = new SbtetCircularService(sbtetClient, snapshotService, null, mapper);
        JsonNode fallbackCirculars = restartedService.getActiveCirculars();
        assertEquals(1, fallbackCirculars.size());
        assertEquals("DEC-2026 Exam Fee", fallbackCirculars.get(0).path("Notification").asText());
    }

    @Test
    void hallticketViewAndMonthsPersistLiveResponsesAndSurviveOutage() {
        SbtetApiSnapshotRepository snapshotRepo = inMemorySnapshotRepo();
        SbtetSnapshotService snapshotService = new SbtetSnapshotService(snapshotRepo, mapper);
        RestTemplate restTemplate = mock(RestTemplate.class);
        CacheConfig cacheConfig = new CacheConfig();
        CacheManager cacheManager = cacheConfig.cacheManager();
        ((SimpleCacheManager) cacheManager).afterPropertiesSet();

        HallticketService service = new HallticketService(restTemplate, mapper, snapshotService, null, cacheManager);

        String suppMonths = "{\"Table\":[{\"ResponceCode\":\"200\"}],\"Table1\":[{\"Id\":104,\"ExamYearMonth\":\"DEC-2026\"}]}";
        when(restTemplate.getForObject(contains("GetExamMonthYearForHallticketandFeepayment"), eq(String.class), eq(2)))
                .thenReturn(suppMonths);

        String validBacklogTicket = "{\"Table\":[{\"ResponseCode\":\"200\"}],\"Table1\":[{\"Pin\":\"24047-CS-023\",\"Name\":\"Student A\"}],\"Table2\":[{\"yrsem\":\"1SEM\",\"sub1\":\"CS-101\"}]}";
        when(restTemplate.getForObject(contains("GetBacklogHallticket"), eq(String.class), eq("123"), eq(104), eq("24047-CS-023"), eq(2)))
                .thenReturn(validBacklogTicket);

        assertEquals("DEC-2026", service.getExamMonths(2).path("Table1").get(0).path("ExamYearMonth").asText());
        assertEquals("Student A", service.getHallticket("24047-CS-023", "123", 104, 2).path("Table1").get(0).path("Name").asText());

        // Evict in-memory cache and simulate total SBTET timeout outage
        cacheManager.getCache(CacheConfig.SBTET_DISCOVERY_CACHE).clear();
        reset(restTemplate);
        when(restTemplate.getForObject(anyString(), eq(String.class), anyInt()))
                .thenThrow(new ResourceAccessException("Connection timed out"));
        when(restTemplate.getForObject(anyString(), eq(String.class), any(), any(), any(), any()))
                .thenThrow(new ResourceAccessException("Connection timed out"));

        JsonNode offlineMonths = service.getExamMonths(2);
        JsonNode offlineTicket = service.getHallticket("24047-CS-023", "123", 104, 2);
        assertEquals(104, offlineMonths.path("Table1").get(0).path("Id").asInt());
        assertEquals("24047-CS-023", offlineTicket.path("Table1").get(0).path("Pin").asText());
    }

    @Test
    void feeResultsAndCoursesServeStoredSnapshotsDuringSbtetOutage() throws Exception {
        SbtetApiSnapshotRepository snapshotRepo = inMemorySnapshotRepo();
        SbtetSnapshotService snapshotService = new SbtetSnapshotService(snapshotRepo, mapper);
        SbtetClient sbtetClient = mock(SbtetClient.class);

        SbtetFeeService feeService = new SbtetFeeService(sbtetClient, null, mapper, null);
        feeService.setSnapshotService(snapshotService);

        JsonNode challans = mapper.readTree("{\"Table\":[{\"ChallanNumber\":\"CH-999\"}]}");
        when(sbtetClient.getChallanNumbers(104, "24047-CS-023")).thenReturn(challans);
        Map<String, Object> challanDetail = Map.of("success", true, "receiptDetails", Map.of("feeAmount", "650.00"));
        when(sbtetClient.findChallanDetails("CH-999")).thenReturn(challanDetail);

        assertEquals("CH-999", feeService.getChallanNumbers(104, "24047-CS-023").path("Table").get(0).path("ChallanNumber").asText());
        assertEquals("650.00", ((Map<?, ?>) feeService.getChallanDetails("CH-999").get("receiptDetails")).get("feeAmount"));

        // Course academic year & college summary live + outage fallback
        CourseService courseService = new CourseService(sbtetClient, mock(CourseRepository.class), mock(CollegeCourseRepository.class));
        courseService.setSnapshotService(snapshotService);
        when(sbtetClient.getCurrentAcademicYearLiveOrThrow()).thenReturn("2027-28");
        when(sbtetClient.getCollegeSummary()).thenReturn(mapper.readTree("[{\"TypeName\":\"Government\",\"CollegeCount\":59,\"TotalIntake\":17130}]"));
        assertEquals("2027-28", courseService.getCurrentAcademicYearLive());
        assertEquals(2, courseService.getCollegeSummary().size());

        SbtetResultService resultService = new SbtetResultService(
                sbtetClient, mock(SbtetSchemeRepository.class), mock(SbtetExamTypeRepository.class),
                mock(SbtetSemesterRepository.class), mock(SbtetExamMonthYearRepository.class)
        );
        resultService.setResilienceDependencies(snapshotService, null, null, null, null, mapper);

        Map<String, Object> liveConsolidated = new HashMap<>();
        liveConsolidated.put("success", true);
        liveConsolidated.put("studentInfo", Map.of("pin", "24047-CS-023", "name", "Student A"));
        liveConsolidated.put("reportList", List.of(Map.of("subjectCode", "CS-101", "grade", "A+")));
        when(sbtetClient.getConsolidatedResults("24047-CS-023")).thenReturn(liveConsolidated);

        assertEquals(1, ((List<?>) resultService.fetchConsolidatedResults("24047-CS-023").get("reportList")).size());

        // Now SBTET goes down completely!
        reset(sbtetClient);
        when(sbtetClient.getChallanNumbers(anyInt(), anyString())).thenThrow(new SbtetServiceException("Down"));
        when(sbtetClient.findChallanDetails(anyString())).thenThrow(new SbtetServiceException("Down"));
        when(sbtetClient.getConsolidatedResults(anyString())).thenThrow(new SbtetServiceException("Down"));
        when(sbtetClient.getCurrentAcademicYearLiveOrThrow()).thenThrow(new SbtetServiceException("Down"));
        when(sbtetClient.getCollegeSummary()).thenThrow(new SbtetServiceException("Down"));

        assertEquals("CH-999", feeService.getChallanNumbers(104, "24047-CS-023").path("Table").get(0).path("ChallanNumber").asText());
        assertEquals("650.00", ((Map<?, ?>) feeService.getChallanDetails("CH-999").get("receiptDetails")).get("feeAmount"));
        assertEquals("Student A", ((Map<?, ?>) resultService.fetchConsolidatedResults("24047-CS-023").get("studentInfo")).get("name"));
        assertEquals("2027-28", courseService.getCurrentAcademicYearLive());
        assertEquals(2, courseService.getCollegeSummary().size());
    }

    @Test
    void consolidatedAndLiveAttendanceFallBackToStructuredDbTablesIfNoSnapshotExistsYet() {
        SbtetApiSnapshotRepository snapshotRepo = inMemorySnapshotRepo();
        SbtetSnapshotService snapshotService = new SbtetSnapshotService(snapshotRepo, mapper);
        SbtetClient sbtetClient = mock(SbtetClient.class);
        when(sbtetClient.getConsolidatedResults(anyString())).thenThrow(new SbtetServiceException("SBTET down"));

        StudentRepository studentRepo = mock(StudentRepository.class);
        DiplomaSubjectProgressRepository progressRepo = mock(DiplomaSubjectProgressRepository.class);
        AttendanceRepository attRepo = mock(AttendanceRepository.class);

        Student st = new Student();
        st.setId(7L);
        st.setPin("24047-CS-023");
        st.setFullName("Offline Student");
        st.setSchemeCode("C24");
        st.setCgpa(new BigDecimal("8.95"));

        DiplomaSubjectProgress sub = new DiplomaSubjectProgress();
        sub.setStudentId(7L);
        sub.setPin("24047-CS-023");
        sub.setSemId(1);
        sub.setSemesterLabel("1SEM");
        sub.setSubjectCode("SC-101");
        sub.setSubjectName("Mathematics-I");
        sub.setLatestStatus("PASSED");
        sub.setHybridGrade("A");
        sub.setGradePoint(9);
        sub.setMaxCredits(4.0);
        sub.setCreditsGained(4.0);

        when(studentRepo.findByPin("24047-CS-023")).thenReturn(Optional.of(st));
        when(progressRepo.findByStudentIdOrderBySemIdAscSubjectOrderAscSubjectCodeAsc(7L)).thenReturn(List.of(sub));

        SbtetResultService resultService = new SbtetResultService(
                sbtetClient, mock(SbtetSchemeRepository.class), mock(SbtetExamTypeRepository.class),
                mock(SbtetSemesterRepository.class), mock(SbtetExamMonthYearRepository.class)
        );
        resultService.setResilienceDependencies(snapshotService, studentRepo, progressRepo, attRepo, null, mapper);

        Map<String, Object> fallbackConsolidated = resultService.fetchConsolidatedResults("24047-CS-023");
        assertEquals(true, fallbackConsolidated.get("success"));
        assertEquals("Offline Student", ((Map<?, ?>) fallbackConsolidated.get("studentInfo")).get("name"));
        assertEquals(1, ((List<?>) fallbackConsolidated.get("reportList")).size());

        // Also verify AttendanceService.getLiveAttendanceReport falls back to AttendanceRepository
        SbtetAttendanceSyncService syncService = mock(SbtetAttendanceSyncService.class);
        when(syncService.syncStudentAttendance(st)).thenThrow(new SbtetServiceException("SBTET down"));
        Attendance storedAtt = new Attendance();
        storedAtt.setStudentPin("24047-CS-023");
        storedAtt.setWorkingDays(120);
        storedAtt.setPresentDays(108);
        when(attRepo.findByStudentPin("24047-CS-023")).thenReturn(Optional.of(storedAtt));

        AttendanceService attService = new AttendanceService(syncService, attRepo, mock(AttendanceHistoryRepository.class), studentRepo);
        Attendance resolved = attService.getLiveAttendanceReport("24047-CS-023");
        assertEquals(108, resolved.getPresentDays());
    }

    @Test
    void sbtetClientFallsBackToRelayBaseUrlWhenPrimaryFails() throws Exception {
        AtomicInteger primaryHits = new AtomicInteger(0);
        HttpServer primaryServer = HttpServer.create(new InetSocketAddress(0), 0);
        primaryServer.createContext("/AdminService/getCircularsActive", exchange -> {
            primaryHits.incrementAndGet();
            byte[] msg = "Upstream unavailable".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, msg.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(msg);
            }
        });
        primaryServer.start();

        AtomicInteger fallbackHits = new AtomicInteger(0);
        HttpServer fallbackServer = HttpServer.create(new InetSocketAddress(0), 0);
        fallbackServer.createContext("/AdminService/getCircularsActive", exchange -> {
            fallbackHits.incrementAndGet();
            String inner = "{\"Table\":[{\"ID\":2087,\"Title\":\"Mid-II Timetable JAN-2027\"}]}";
            String doubleEncoded = mapper.writeValueAsString(inner);
            byte[] bytes = doubleEncoded.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        fallbackServer.start();

        try {
            String primaryUrl = "http://localhost:" + primaryServer.getAddress().getPort();
            String fallbackUrl = "http://localhost:" + fallbackServer.getAddress().getPort();
            SbtetClient client = new SbtetClient(RestClient.builder(), mapper, primaryUrl, fallbackUrl);

            JsonNode circulars = client.getActiveCirculars();
            assertTrue(circulars.isArray());
            assertEquals(1, circulars.size());
            assertEquals(2087, circulars.get(0).path("ID").asInt());
            assertEquals("Mid-II Timetable JAN-2027", circulars.get(0).path("Title").asText());
            assertEquals(1, primaryHits.get());
            assertEquals(1, fallbackHits.get());

            // Second call during fallback pinning goes directly to relay without hitting primary timeout again
            JsonNode secondCall = client.getActiveCirculars();
            assertEquals(2087, secondCall.get(0).path("ID").asInt());
            assertEquals(1, primaryHits.get());
            assertEquals(2, fallbackHits.get());
        } finally {
            primaryServer.stop(0);
            fallbackServer.stop(0);
        }
    }

    @Test
    void circularServiceForceRefreshBypassesCacheAndLogFallbackIncludesTitleAndId() throws Exception {
        SbtetApiSnapshotRepository snapshotRepo = inMemorySnapshotRepo();
        SbtetSnapshotService snapshotService = new SbtetSnapshotService(snapshotRepo, mapper);
        CircularIntelligenceLogRepository logRepo = mock(CircularIntelligenceLogRepository.class);
        SbtetClient sbtetClient = mock(SbtetClient.class);

        when(sbtetClient.getActiveCirculars()).thenReturn(
                mapper.readTree("[{\"ID\":2086,\"Title\":\"Old Notification\"}]"),
                mapper.readTree("[{\"ID\":2087,\"Title\":\"New Dec-28 Notification\"}]")
        );

        SbtetCircularService service = new SbtetCircularService(sbtetClient, snapshotService, logRepo, mapper);

        assertEquals(2086, service.getActiveCirculars().get(0).path("ID").asInt());
        // Cached without refresh
        assertEquals(2086, service.getActiveCirculars(false).get(0).path("ID").asInt());
        verify(sbtetClient, times(1)).getActiveCirculars();

        // Force refresh bypasses cache and persists new 2087 snapshot
        JsonNode refreshed = service.getActiveCirculars(true);
        assertEquals(2087, refreshed.get(0).path("ID").asInt());
        verify(sbtetClient, times(2)).getActiveCirculars();

        // Also test CircularIntelligenceLog fallback formatting on a fresh instance with empty snapshots
        SbtetClient failingClient = mock(SbtetClient.class);
        when(failingClient.getActiveCirculars()).thenThrow(new SbtetServiceException("Down"));
        CircularIntelligenceLog logEntry = new CircularIntelligenceLog();
        logEntry.setId(99L);
        logEntry.setTitle("Fallback Log Circular");
        logEntry.setCircularType("Pre-Examination");
        logEntry.setNotificationDate("2026-12-28T00:00:00");
        logEntry.setPdfUrl("https://sbtet.telangana.gov.in/downloads/test.pdf");
        logEntry.setProcessedAt(LocalDateTime.of(2026, 12, 28, 12, 0));
        when(logRepo.findAllByOrderByProcessedAtDesc(any(Pageable.class))).thenReturn(List.of(logEntry));

        SbtetCircularService fallbackOnly = new SbtetCircularService(failingClient, null, logRepo, mapper);
        JsonNode fromLogs = fallbackOnly.getActiveCirculars(true);
        assertEquals(99L, fromLogs.get(0).path("ID").asLong());
        assertEquals("Fallback Log Circular", fromLogs.get(0).path("Title").asText());
        assertEquals("Fallback Log Circular", fromLogs.get(0).path("Notification").asText());
    }

    @Test
    void attendanceAutomationFailsOverToRelayAndPreparesStudentEmails() throws Exception {
        AtomicInteger primaryHits = new AtomicInteger(0);
        HttpServer primaryServer = HttpServer.create(new InetSocketAddress(0), 0);
        primaryServer.createContext("/PreExamination/getAttendanceReport", exchange -> {
            primaryHits.incrementAndGet();
            byte[] msg = "Geo blocked".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, msg.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(msg);
            }
        });
        primaryServer.start();

        AtomicInteger fallbackHits = new AtomicInteger(0);
        HttpServer fallbackServer = HttpServer.create(new InetSocketAddress(0), 0);
        fallbackServer.createContext("/PreExamination/getAttendanceReport", exchange -> {
            fallbackHits.incrementAndGet();
            String inner = "{\"Table\":[{\"Name\":\"Sanath Kumar\",\"Pin\":\"24047-CS-023\",\"Percentage\":85.19,"
                    + "\"ExamsPer\":25.56,\"ExamsNDP\":23,\"ExamsWorkingDays\":90,\"NumberOfDaysPresent\":23,\"WorkingDays\":27}]}";
            String doubleEncoded = mapper.writeValueAsString(inner);
            byte[] bytes = doubleEncoded.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        fallbackServer.start();

        try {
            JdbcTemplate jdbc = mock(JdbcTemplate.class);
            when(jdbc.queryForList(contains("FROM users WHERE role = 'STUDENT'"), eq(String.class)))
                    .thenReturn(List.of("24047-CS-023", "24047-CS-024"));
            when(jdbc.query(contains("FROM attendance_history"), any(ResultSetExtractor.class), anyString()))
                    .thenReturn(null);
            when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM attendance_history"), eq(Integer.class), anyString(), any(LocalDate.class)))
                    .thenReturn(0);
            when(jdbc.update(contains("UPDATE attendance SET"), any(), any(), any(), any(), any(), any(), any(), any(), anyString()))
                    .thenReturn(0);
            when(jdbc.queryForList(contains("SELECT email FROM users"), eq(String.class), eq("24047-CS-023")))
                    .thenReturn(List.of("sanath@example.com"));
            when(jdbc.queryForList(contains("SELECT email FROM users"), eq(String.class), eq("24047-CS-024")))
                    .thenReturn(List.of("student2@example.com"));

            String primaryUrl = "http://localhost:" + primaryServer.getAddress().getPort();
            String fallbackUrl = "http://localhost:" + fallbackServer.getAddress().getPort();
            AttendanceAutomationService automationService = new AttendanceAutomationService(
                    jdbc, new RestTemplate(), primaryUrl, fallbackUrl
            );

            AttendanceAutomationService.AttendanceAutomationResult result = automationService.processAndPrepareEmails();

            assertEquals("SUCCESS", result.getStatus());
            assertEquals(2, result.getTotalProcessed());
            assertEquals(2, result.getEmailsCount());
            assertEquals("sanath@example.com", result.getEmails().get(0).getTo());
            assertTrue(result.getEmails().get(0).getBody().contains("85.19%"));
            assertTrue(result.getEmails().get(0).getBody().contains("25.56%"));
            // Primary tried once for first PIN, then second PIN pinned directly to fallback relay
            assertEquals(1, primaryHits.get());
            assertEquals(2, fallbackHits.get());
            // Verify INSERT fallback ran when UPDATE affected 0 rows
            verify(jdbc, times(2)).update(contains("INSERT INTO attendance "), any(), any(), any(), any(), any(), any(), any(), any(), any());
        } finally {
            primaryServer.stop(0);
            fallbackServer.stop(0);
        }
    }
}
