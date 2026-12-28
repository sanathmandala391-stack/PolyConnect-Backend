package com.polyconnect.service;

import com.polyconnect.repository.CollegeCourseRepository;
import com.polyconnect.repository.CourseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Periodically warms and persists all global SBTET discovery feeds into PostgreSQL/MySQL
 * (`sbtet_api_snapshots`) so every portal dropdown, homepage feed, hall ticket session,
 * fee session, course list, and counter keeps serving real stored data if SBTET goes down.
 */
@Service
public class SbtetResilienceSyncService {

    private static final Logger log = LoggerFactory.getLogger(SbtetResilienceSyncService.class);

    private final SbtetCircularService circularService;
    private final HallticketService hallticketService;
    private final SbtetFeeService feeService;
    private final SbtetResultService resultService;
    private final CourseService courseService;
    private final SbtetSnapshotService snapshotService;
    private final CourseRepository courseRepository;
    private final CollegeCourseRepository collegeCourseRepository;
    private final SyncStatusService syncStatusService;

    @Autowired
    public SbtetResilienceSyncService(
            SbtetCircularService circularService,
            HallticketService hallticketService,
            SbtetFeeService feeService,
            SbtetResultService resultService,
            CourseService courseService,
            SbtetSnapshotService snapshotService,
            CourseRepository courseRepository,
            CollegeCourseRepository collegeCourseRepository,
            SyncStatusService syncStatusService
    ) {
        this.circularService = circularService;
        this.hallticketService = hallticketService;
        this.feeService = feeService;
        this.resultService = resultService;
        this.courseService = courseService;
        this.snapshotService = snapshotService;
        this.courseRepository = courseRepository;
        this.collegeCourseRepository = collegeCourseRepository;
        this.syncStatusService = syncStatusService;
    }

    /**
     * Runs 15 seconds after startup and then every 30 minutes to keep persistent DB snapshots fresh.
     */
    @Scheduled(fixedDelay = 1800000L, initialDelay = 15000L)
    public void scheduledGlobalSnapshotWarmup() {
        syncAllGlobalFeeds();
    }

    public Map<String, Object> syncAllGlobalFeeds() {
        Map<String, String> outcomes = new LinkedHashMap<>();

        runStep("circulars", () -> circularService.getActiveCirculars(true), outcomes);
        runStep("hallticketMonthsRegular", () -> hallticketService.getExamMonths(HallticketService.STUDENT_TYPE_REGULAR), outcomes);
        runStep("hallticketMonthsSupplementary", () -> hallticketService.getExamMonths(HallticketService.STUDENT_TYPE_SUPPLEMENTARY), outcomes);
        runStep("feeMonthsRegular", () -> feeService.getExamMonthYear("Regular"), outcomes);
        runStep("feeMonthsBacklog", () -> feeService.getExamMonthYear("Backlog"), outcomes);
        runStep("liveSchemes", () -> resultService.getLiveSchemeDiscovery(), outcomes);
        runStep("liveExamTypes", () -> resultService.getLiveExamTypeDiscovery(), outcomes);
        runStep("visitorCount", () -> resultService.getWebsiteVisitorCount(), outcomes);
        runStep("serviceCounts", () -> resultService.getStudentServicesCounts(), outcomes);
        runStep("academicYear", () -> courseService.getCurrentAcademicYearLive(), outcomes);
        runStep("collegeSummary", () -> courseService.getCollegeSummary(), outcomes);

        runStep("coursesSeedIfEmpty", () -> {
            if (courseRepository.count() == 0) {
                courseService.syncCourses();
            }
            if (collegeCourseRepository.count() == 0 && courseRepository.count() > 0) {
                courseService.syncCollegeWiseCourses();
            }
        }, outcomes);

        long succeeded = outcomes.values().stream().filter("OK"::equals).count();
        if (succeeded > 0 && syncStatusService != null) {
            try {
                syncStatusService.markSyncCompletedNow();
            } catch (Exception ignored) {}
        }

        long totalSnapshots = snapshotService != null ? snapshotService.countSnapshots() : 0L;
        log.info("SBTET global snapshot warm-up finished: {}/{} tasks OK, {} total DB snapshots stored.",
                succeeded, outcomes.size(), totalSnapshots);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", "COMPLETED");
        summary.put("succeeded", succeeded);
        summary.put("totalTasks", outcomes.size());
        summary.put("totalSnapshotsStored", totalSnapshots);
        summary.put("tasks", outcomes);
        return summary;
    }

    private void runStep(String name, Runnable task, Map<String, String> outcomes) {
        try {
            task.run();
            outcomes.put(name, "OK");
        } catch (Exception ex) {
            log.debug("Global SBTET sync task '{}' skipped cleanly: {}", name, ex.getMessage());
            outcomes.put(name, "FALLBACK_OR_SKIPPED: " + ex.getMessage());
        }
    }
}
