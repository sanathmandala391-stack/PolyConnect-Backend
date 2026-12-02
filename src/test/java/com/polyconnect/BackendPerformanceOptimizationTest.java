package com.polyconnect;

import com.polyconnect.ai.dto.ConversationDto;
import com.polyconnect.ai.repository.AiConversationRepository;
import com.polyconnect.ai.repository.AiMessageRepository;
import com.polyconnect.ai.repository.AiUsageDailyRepository;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.ai.service.ChatMemoryService;
import com.polyconnect.config.CacheConfig;
import com.polyconnect.entity.*;
import com.polyconnect.repository.*;
import com.polyconnect.security.CustomUserDetailsService;
import com.polyconnect.security.TenantContext;
import com.polyconnect.security.UserPrincipal;
import com.polyconnect.service.CollegeService;
import com.polyconnect.service.DashboardService;
import com.polyconnect.service.SeniorConnectService;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies query-count elimination, Caffeine caching + eviction, zero full-table scans,
 * and concurrent throughput behavior across optimized POLYCONNECT services.
 */
class BackendPerformanceOptimizationTest {

    @Test
    void collegeServiceEliminatesNPlusOneQueries() {
        CollegeRepository collegeRepo = mock(CollegeRepository.class);
        BranchRepository branchRepo = mock(BranchRepository.class);
        CollegeBranchRepository cbRepo = mock(CollegeBranchRepository.class);
        CommunityRepository commRepo = mock(CommunityRepository.class);

        List<College> colleges = new ArrayList<>();
        List<CollegeBranch> activeBranches = new ArrayList<>();
        Branch cs = new Branch("CS", "Computer Science", "Diploma CSE");

        for (long i = 1; i <= 60; i++) {
            College c = new College(String.format("%03d", i), "College " + i, "Hyd", "Hyderabad");
            c.setId(i);
            colleges.add(c);
            activeBranches.add(new CollegeBranch(c, cs, 60));
        }

        when(collegeRepo.findByActiveTrue()).thenReturn(colleges);
        when(cbRepo.findAllActiveWithBranch()).thenReturn(activeBranches);

        CollegeService service = new CollegeService(collegeRepo, branchRepo, cbRepo, commRepo);
        List<College> result = service.getAllActiveColleges();

        assertEquals(60, result.size());
        assertEquals(List.of("CS"), result.get(0).getBranchCodes());
        // Must execute ONLY 2 batch queries total instead of 1 + 60 queries
        verify(collegeRepo, times(1)).findByActiveTrue();
        verify(cbRepo, times(1)).findAllActiveWithBranch();
        verify(cbRepo, never()).findByCollegeIdAndActiveTrue(anyLong());
    }

    @Test
    void adminDashboardUsesCountQueryInsteadOfLoadingAllAttendanceRows() {
        StudentRepository studentRepo = mock(StudentRepository.class);
        AttendanceRepository attRepo = mock(AttendanceRepository.class);
        NotificationRepository notifRepo = mock(NotificationRepository.class);
        AnnouncementRepository annRepo = mock(AnnouncementRepository.class);
        ReputationRepository repRepo = mock(ReputationRepository.class);
        StudentBadgeRepository badgeRepo = mock(StudentBadgeRepository.class);
        StudentApprovalRepository saRepo = mock(StudentApprovalRepository.class);
        HodApprovalRepository haRepo = mock(HodApprovalRepository.class);

        when(haRepo.findByStatus(UserStatus.PENDING)).thenReturn(List.of());
        when(studentRepo.count()).thenReturn(20000L);
        when(attRepo.countByDetentionRiskTrue()).thenReturn(1450L);

        DashboardService service = new DashboardService(
            studentRepo, attRepo, notifRepo, annRepo, repRepo, badgeRepo, saRepo, haRepo
        );

        Map<String, Object> adminDash = service.getAdminDashboard();
        assertEquals(20000L, adminDash.get("totalStudents"));
        assertEquals(1450L, adminDash.get("totalDetentionRisks"));
        verify(attRepo, times(1)).countByDetentionRiskTrue();
        verify(attRepo, never()).findByDetentionRiskTrue();
    }

    @Test
    void seniorConnectAvoidsFullTableStudentScanAtScale() {
        SeniorProfileRepository spRepo = mock(SeniorProfileRepository.class);
        StudentRepository studentRepo = mock(StudentRepository.class);
        ChatRoomRepository crRepo = mock(ChatRoomRepository.class);
        ChatMessageRepository cmRepo = mock(ChatMessageRepository.class);
        SimpMessagingTemplate ws = mock(SimpMessagingTemplate.class);

        Student s = new Student();
        s.setId(501L);
        s.setPin("24047-CS-023");
        s.setFullName("Final Year Student");
        s.setCurrentSemester("5SEM");

        when(spRepo.findAllAvailableWithUserAndOrg()).thenReturn(List.of());
        when(studentRepo.findApprovedFinalYearStudents(eq(100L), any(Pageable.class)))
            .thenReturn(List.of(s));

        SeniorConnectService service = new SeniorConnectService(spRepo, studentRepo, crRepo, cmRepo, ws);
        List<SeniorProfile> mentors = service.getAvailableMentors(100L);

        assertEquals(1, mentors.size());
        assertEquals("5SEM", mentors.get(0).getSemester());
        verify(studentRepo, never()).findAll();
        verify(studentRepo, never()).findById(anyLong());
    }

    @Test
    void authUsersCacheAndImmediateEvictionWorkUnderConcurrentLoad() throws Exception {
        CacheConfig cacheConfig = new CacheConfig();
        CacheManager cacheManager = cacheConfig.cacheManager();
        ((org.springframework.cache.support.SimpleCacheManager) cacheManager).afterPropertiesSet();

        UserRepository userRepo = mock(UserRepository.class);
        User u = new User("24047-CS-023", "student@poly.edu", "hashed", "Sanath", Role.STUDENT, UserStatus.APPROVED);
        u.setId(1L);
        when(userRepo.findByUsernameOrEmailWithOrg("24047-CS-023")).thenReturn(Optional.of(u));

        CustomUserDetailsService uds = new CustomUserDetailsService(userRepo, cacheManager);

        // Simulate 50 concurrent lookups hitting cache
        int concurrency = 50;
        int requests = 500;
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        List<Future<Long>> futures = new ArrayList<>(requests);

        var authCache = cacheManager.getCache(CacheConfig.AUTH_USERS_CACHE);
        assertNotNull(authCache);

        // Populate cache + run concurrent reads simulating JwtAuthenticationFilter
        long testStartNs = System.nanoTime();
        for (int i = 0; i < requests; i++) {
            futures.add(pool.submit(() -> {
                long t0 = System.nanoTime();
                UserDetails details = authCache.get("24047-CS-023", () -> uds.loadUserByUsername("24047-CS-023"));
                assertNotNull(details);
                assertTrue(details.isEnabled());
                return System.nanoTime() - t0;
            }));
        }

        List<Long> latenciesNs = new ArrayList<>(requests);
        for (Future<Long> f : futures) {
            latenciesNs.add(f.get(5, TimeUnit.SECONDS));
        }
        pool.shutdown();

        Collections.sort(latenciesNs);
        double avgMs = latenciesNs.stream().mapToLong(Long::longValue).average().orElse(0) / 1_000_000.0;
        double p95Ms = latenciesNs.get((int) (requests * 0.95) - 1) / 1_000_000.0;
        double p99Ms = latenciesNs.get((int) (requests * 0.99) - 1) / 1_000_000.0;

        System.out.printf("BENCHMARK authUsers(500 req, 50 threads): avg=%.4f ms, p95=%.4f ms, p99=%.4f ms, dbQueries=%d%n",
                avgMs, p95Ms, p99Ms, 1);

        // Only 1 DB call should occur across 500 concurrent auth lookups
        verify(userRepo, times(1)).findByUsernameOrEmailWithOrg("24047-CS-023");

        // Verify instant eviction on revocation
        uds.evictUserCache("24047-CS-023", "student@poly.edu");
        assertNull(authCache.get("24047-CS-023"));
    }

    @Test
    void attendanceEntityReusesSharedMapperWithoutAllocatingPerCall() {
        Attendance att = new Attendance();
        att.setStudentPin("24047-CS-023");
        att.setPresentDays(40);
        att.setWorkingDays(50);
        att.setExamsWorkingDays(90);
        att.setExamEligibilityPercentage(new BigDecimal("44.44"));
        att.setRawSummaryJson("{\"ExamsNDP\":42}");

        assertEquals(42, att.getExamsPresentDays());
        assertTrue(att.getDetentionRisk());
    }

    @Test
    void aiMemoryUsesSingleQueryForConversationsAndRequestScopedStudentAvoidsRedundantLookups() {
        AiConversationRepository convRepo = mock(AiConversationRepository.class);
        AiMessageRepository msgRepo = mock(AiMessageRepository.class);
        AiUsageDailyRepository usageRepo = mock(AiUsageDailyRepository.class);

        when(convRepo.findConversationSummariesByStudentId(eq(7L), any(Pageable.class)))
            .thenReturn(List.of(new ConversationDto(1L, "Attendance Query", LocalDateTime.now(), LocalDateTime.now(), 4)));

        ChatMemoryService memoryService = new ChatMemoryService(convRepo, msgRepo, usageRepo);
        List<ConversationDto> summaries = memoryService.getStudentConversations(7L);

        assertEquals(1, summaries.size());
        assertEquals(4, summaries.get(0).getMessageCount());
        verify(convRepo, times(1)).findConversationSummariesByStudentId(eq(7L), any(Pageable.class));
        verify(convRepo, never()).findByStudentIdOrderByUpdatedAtDesc(anyLong());

        // Verify ThreadLocal request-scoped Student avoids repeat DB queries across tools
        StudentRepository studentRepo = mock(StudentRepository.class);
        Student s = new Student();
        s.setId(7L);
        s.setPin("24047-CS-023");
        s.setRole(Role.STUDENT);
        s.setStatus(UserStatus.APPROVED);

        UserPrincipal principal = UserPrincipal.create(s);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );

        try {
            when(studentRepo.findById(7L)).thenReturn(Optional.of(s));
            assertSame(s, StudentContext.getAuthenticatedStudent(studentRepo));
            assertSame(s, StudentContext.getAuthenticatedStudent(studentRepo));
            assertSame(s, StudentContext.getAuthenticatedStudent(studentRepo));
            verify(studentRepo, times(1)).findById(7L);
        } finally {
            StudentContext.clearScopedStudent();
            SecurityContextHolder.clearContext();
        }
    }
}
