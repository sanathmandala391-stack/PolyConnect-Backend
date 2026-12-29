package com.polyconnect.integration.sbtet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.polyconnect.entity.Attendance;
import com.polyconnect.entity.AttendanceHistory;
import com.polyconnect.entity.Notification;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.AttendanceHistoryRepository;
import com.polyconnect.repository.AttendanceRepository;
import com.polyconnect.repository.NotificationRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.SbtetResultService;
import com.polyconnect.service.SbtetSnapshotService;
import com.polyconnect.service.SyncStatusService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SbtetAttendanceSyncService {

    private static final Logger log = LoggerFactory.getLogger(SbtetAttendanceSyncService.class);
    private static final int SYNC_BATCH_SIZE = 50;

    private final ObjectMapper objectMapper;
    private final SyncStatusService syncStatusService;
    private final SbtetClient sbtetClient;
    private final StudentRepository studentRepository;
    private final AttendanceRepository attendanceRepository;
    private final AttendanceHistoryRepository attendanceHistoryRepository;
    private final NotificationRepository notificationRepository;
    private final TransactionTemplate transactionTemplate;

    // Coalesces simultaneous requests for the exact same student PIN (e.g. parallel dashboard/attendance calls)
    private final ConcurrentHashMap<String, Object> pinLocks = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private SbtetSnapshotService snapshotService;

    public SbtetAttendanceSyncService(
            ObjectMapper objectMapper,
            SyncStatusService syncStatusService,
            SbtetClient sbtetClient,
            StudentRepository studentRepository,
            AttendanceRepository attendanceRepository,
            AttendanceHistoryRepository attendanceHistoryRepository,
            NotificationRepository notificationRepository,
            TransactionTemplate transactionTemplate
    ) {
        this.objectMapper = objectMapper;
        this.syncStatusService = syncStatusService;
        this.sbtetClient = sbtetClient;
        this.studentRepository = studentRepository;
        this.attendanceRepository = attendanceRepository;
        this.attendanceHistoryRepository = attendanceHistoryRepository;
        this.notificationRepository = notificationRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Off-peak daily attendance synchronization job.
     * Uses paginated student batches and short per-student transactions (never holds DB connections across HTTP calls).
     */
    @Scheduled(cron = "${polyconnect.sbtet.sync-cron:0 0 2 * * ?}", zone = "Asia/Kolkata")
    public void syncAllStudentsAttendance() {
        int page = 0;
        Page<Student> slice;
        do {
            slice = studentRepository.findAll(PageRequest.of(page, SYNC_BATCH_SIZE));
            for (Student student : slice.getContent()) {
                try {
                    syncStudentAttendance(student);
                } catch (Exception e) {
                    log.warn("Attendance sync failed for PIN {}: {}", student.getPin(), e.getMessage());
                }
            }
            page++;
        } while (slice.hasNext());

        syncStatusService.markSyncCompletedNow();
    }

    /**
     * Synchronizes a single student's attendance:
     * 1) Calls external SBTET API outside any database transaction (prevents HikariCP starvation).
     * 2) Opens a short DB transaction solely for upsert + snapshot + deduplicated alert.
     */
    public Attendance syncStudentAttendance(Student student) {
        Object lock = pinLocks.computeIfAbsent(student.getPin(), k -> new Object());
        synchronized (lock) {
            // Coalesce back-to-back calls within 15 seconds (e.g. React parallel /live + /attendance fetches)
            Attendance existing = attendanceRepository.findByStudentPin(student.getPin()).orElse(null);
            if (existing != null && existing.getLastSyncedAt() != null
                    && existing.getLastSyncedAt().isAfter(LocalDateTime.now().minusSeconds(15))) {
                return existing;
            }

            // Network HTTP call executes OUTSIDE transaction boundary
            Map<String, Object> data = sbtetClient.getAttendanceReport(student.getPin());
            if (snapshotService != null && data != null) {
                snapshotService.saveValue(
                        SbtetResultService.SNAPSHOT_ATTENDANCE_REPORT,
                        SbtetSnapshotService.normalizeKeyPart(student.getPin()),
                        data
                );
            }

            return transactionTemplate.execute(status -> persistSyncedAttendance(student, data));
        }
    }

    private Attendance persistSyncedAttendance(Student student, Map<String, Object> data) {
        Attendance attendance = attendanceRepository.findByStudentPin(student.getPin())
                .orElseGet(() -> {
                    Attendance att = new Attendance();
                    att.setStudentPin(student.getPin());
                    return att;
                });

        if (student.getCollege() != null) attendance.setCollegeId(student.getCollege().getId());
        if (student.getBranch() != null) attendance.setBranchId(student.getBranch().getId());

        int workingDays = (int) data.getOrDefault("workingDays", 0);
        int presentDays = (int) data.getOrDefault("presentDays", 0);
        int absentDays = (int) data.getOrDefault("absentDays", 0);
        int examsWorkingDays = (int) data.getOrDefault("examsWorkingDays", workingDays);
        int examsPresentDays = (int) data.getOrDefault("examsPresentDays", presentDays);
        BigDecimal currentStanding = (BigDecimal) data.getOrDefault("currentStandingPercentage", BigDecimal.ZERO);
        BigDecimal examEligibility = (BigDecimal) data.getOrDefault("examEligibilityPercentage", BigDecimal.ZERO);
        boolean isRisk = (boolean) data.getOrDefault("isDetentionRisk", false);

        attendance.setAttendeeId((String) data.get("attendeeId"));
        attendance.setSemester((String) data.get("semester"));
        attendance.setWorkingDays(workingDays);
        attendance.setPresentDays(presentDays);
        attendance.setExamsPresentDays(examsPresentDays);
        attendance.setAbsentDays(absentDays);
        attendance.setExamsWorkingDays(examsWorkingDays);
        attendance.setCurrentStandingPercentage(currentStanding);
        attendance.setExamEligibilityPercentage(examEligibility);
        attendance.setDetentionRisk(isRisk);
        attendance.setLastSyncedAt(LocalDateTime.now());

        if (data.containsKey("summary") && data.get("summary") != null) {
            try {
                attendance.setRawSummaryJson(objectMapper.writeValueAsString(data.get("summary")));
            } catch (Exception e) {
                log.warn("Failed to serialize raw summary for PIN {}", student.getPin());
            }
        }
        if (data.containsKey("dailyRecords") && data.get("dailyRecords") != null) {
            try {
                attendance.setRawCalendarJson(objectMapper.writeValueAsString(data.get("dailyRecords")));
            } catch (Exception e) {
                log.warn("Failed to serialize raw calendar for PIN {}", student.getPin());
            }
        }
        if (data.containsKey("monthLookup") && data.get("monthLookup") != null) {
            try {
                attendance.setRawMonthLookupJson(objectMapper.writeValueAsString(data.get("monthLookup")));
            } catch (Exception e) {
                log.warn("Failed to serialize raw month lookup for PIN {}", student.getPin());
            }
        }

        Object dailyRecordsRaw = data.get("dailyRecords");
        if (dailyRecordsRaw instanceof JsonNode table1Node && table1Node.isArray()) {
            Map<String, String> dailyMap = new LinkedHashMap<>();
            for (JsonNode day : table1Node) {
                String month = day.path("AttendanceMonth").asText("");
                String dayNum = day.path("Day").asText("");
                String dayStatus = day.path("Status").asText("-");
                if (!month.isBlank() && !dayNum.isBlank()) {
                    dailyMap.put(month + "-" + dayNum, dayStatus);
                }
            }
            try {
                attendance.setDailyRecordsJson(objectMapper.writeValueAsString(dailyMap));
            } catch (Exception e) {
                log.warn("Failed to serialize daily records for PIN {}: {}", student.getPin(), e.getMessage());
            }
        }

        Attendance savedAttendance = attendanceRepository.save(attendance);

        // Skip redundant Student table update if cached metrics haven't changed
        boolean studentChanged =
                !Objects.equals(student.getCurrentStandingPercentage(), currentStanding)
                || !Objects.equals(student.getExamEligibilityPercentage(), examEligibility)
                || !Objects.equals(student.getDetentionRisk(), isRisk);

        if (studentChanged) {
            student.setCurrentStandingPercentage(currentStanding);
            student.setExamEligibilityPercentage(examEligibility);
            student.setDetentionRisk(isRisk);
            studentRepository.save(student);
        }

        LocalDate today = LocalDate.now();
        if (!attendanceHistoryRepository.existsByStudentPinAndSnapshotDate(student.getPin(), today)) {
            AttendanceHistory history = new AttendanceHistory(
                    student.getPin(),
                    today,
                    currentStanding,
                    examEligibility,
                    presentDays,
                    workingDays,
                    examsWorkingDays
            );
            attendanceHistoryRepository.save(history);
        }

        // Deduplicate detention alerts: at most one notification per 24 hours per student
        if (isRisk && !notificationRepository.existsByUserIdAndTypeAndCreatedAtAfter(
                student.getId(), "ATTENDANCE_ALERT", LocalDateTime.now().minusHours(24))) {
            Notification alert = new Notification(
                    student,
                    "Attendance Detention Risk Alert",
                    "Your exam eligibility attendance is " + examEligibility + "%, which is below the mandatory 75% SBTET threshold.",
                    "ATTENDANCE_ALERT",
                    "/student/attendance"
            );
            notificationRepository.save(alert);
        }

        return savedAttendance;
    }
}
