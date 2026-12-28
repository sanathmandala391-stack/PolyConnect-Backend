    package com.polyconnect.controller;

    import com.fasterxml.jackson.databind.JsonNode;
    import com.polyconnect.entity.SbtetExamMonthYear;
    import com.polyconnect.entity.SbtetExamType;
    import com.polyconnect.entity.SbtetScheme;
    import com.polyconnect.entity.SbtetSemester;
    import com.polyconnect.service.SbtetCircularService;
    import com.polyconnect.service.SbtetResilienceSyncService;
    import com.polyconnect.service.SbtetResultService;
    import com.polyconnect.service.SbtetSnapshotService;
    import com.polyconnect.service.SyncStatusService;
    import org.springframework.beans.factory.annotation.Autowired;
    import org.springframework.http.ResponseEntity;
    import org.springframework.web.bind.annotation.*;

    import java.util.HashMap;
    import java.util.List;
    import java.util.Map;

    @RestController
    @RequestMapping("/api/sbtet")
    public class SbtetController {

        private final SbtetResultService resultService;
        private final SbtetCircularService circularService;

        @Autowired
        private SyncStatusService syncStatusService;

        @Autowired(required = false)
        private com.polyconnect.service.DiplomaProgressService diplomaProgressService;

        @Autowired(required = false)
        private com.polyconnect.repository.StudentRepository studentRepository;

        @Autowired(required = false)
        private SbtetSnapshotService snapshotService;

        @Autowired(required = false)
        private SbtetResilienceSyncService resilienceSyncService;

        public SbtetController(SbtetResultService resultService, SbtetCircularService circularService) {
            this.resultService = resultService;
            this.circularService= circularService;
        }


        //for sync//

        @GetMapping("/last-sync")
        public Map<String, Object> getLastSync() {
            Map<String, Object> response = new HashMap<>();
            response.put("timestamp", syncStatusService.getLastSyncTimestamp());
            return response;
        }
        /**
         * Stateless live proxy for semester results.
         */
        @GetMapping("/circulars")
        public ResponseEntity<JsonNode> getCirculars(@RequestParam(defaultValue = "false") boolean refresh) {
            return ResponseEntity.ok(circularService.getActiveCirculars(refresh));
        }


        @GetMapping("/results/semester")
        public ResponseEntity<Map<String, Object>> getSemesterResults(
            @RequestParam int examMonthYearId,
            @RequestParam String pin,
            @RequestParam int schemeId,
            @RequestParam int semYearId,
            @RequestParam(defaultValue = "1") int studentTypeId
        ) {
            return ResponseEntity.ok(resultService.fetchSemesterResults(examMonthYearId, pin, schemeId, semYearId, studentTypeId));
        }



        @GetMapping("/consolidated-results")
        public ResponseEntity<Map<String, Object>> getConsolidatedResults(@RequestParam("pin") String pin) {
            Map<String, Object> result = resultService.fetchConsolidatedResults(pin);
            if (diplomaProgressService != null && studentRepository != null
                    && result != null && Boolean.TRUE.equals(result.get("success"))) {
                try {
                    studentRepository.findByPin(pin.trim())
                            .ifPresent(st -> diplomaProgressService.syncFromConsolidatedPayload(st, result));
                } catch (Exception ignored) {}
            }
            return ResponseEntity.ok(result);
        }

        @GetMapping("/student-details")
        public ResponseEntity<Map<String, Object>> getStudentDetails(@RequestParam("pin") String pin) {
            Map<String, Object> result = resultService.getStudentAttendanceReport(pin);
            return ResponseEntity.ok(result);
        }



        /**
         * Stateless live proxy for mid results.
         */
        @GetMapping("/results/mid")
        public ResponseEntity<Map<String, Object>> getMidResults(
            @RequestParam int examTypeId,
            @RequestParam String pin,
            @RequestParam int schemeId,
            @RequestParam int semYearId
        ) {
            return ResponseEntity.ok(resultService.fetchMidResults(examTypeId, pin, schemeId, semYearId));
        }

        @GetMapping("/discovery/schemes")
        public ResponseEntity<List<SbtetScheme>> getSchemes() {
            return ResponseEntity.ok(resultService.getActiveSchemes());
        }

        @GetMapping("/discovery/exam-types")
        public ResponseEntity<List<SbtetExamType>> getExamTypes() {
            return ResponseEntity.ok(resultService.getActiveExamTypes());
        }

        @GetMapping("/discovery/semesters")
        public ResponseEntity<List<SbtetSemester>> getSemesters() {
            return ResponseEntity.ok(resultService.getActiveSemesters());
        }

        @GetMapping("/discovery/exam-month-years")
        public ResponseEntity<List<SbtetExamMonthYear>> getExamMonthYears() {
            return ResponseEntity.ok(resultService.getExamMonthYears());
        }

        @GetMapping("/discovery/live-schemes")
        public ResponseEntity<JsonNode> getLiveSchemes() {
            return ResponseEntity.ok(resultService.getLiveSchemeDiscovery());
        }

        @GetMapping("/discovery/live-exam-types")
        public ResponseEntity<JsonNode> getLiveExamTypes() {
            return ResponseEntity.ok(resultService.getLiveExamTypeDiscovery());
        }

        @GetMapping("/visitor-count")
        public ResponseEntity<JsonNode> getVisitorCount() {
            return ResponseEntity.ok(resultService.getWebsiteVisitorCount());
        }

        @GetMapping("/service-counts")
        public ResponseEntity<JsonNode> getServiceCounts() {
            return ResponseEntity.ok(resultService.getStudentServicesCounts());
        }

        @GetMapping("/resilience/status")
        public ResponseEntity<Map<String, Object>> getResilienceStatus() {
            Map<String, Object> status = new HashMap<>();
            status.put("lastSyncedAt", syncStatusService != null ? syncStatusService.getLastSyncTimestamp() : null);
            status.put("totalSnapshotsStored", snapshotService != null ? snapshotService.countSnapshots() : 0L);
            if (snapshotService != null) {
                Map<String, Long> counts = new HashMap<>();
                for (String key : List.of(
                        "CIRCULARS", "HALLTICKET_MONTHS", "HALLTICKET_VIEW",
                        "FEE_MONTHS", "FEE_CHALLANS", "FEE_CHALLAN_DETAILS",
                        "CONSOLIDATED_RESULTS", "SEMESTER_RESULTS", "MID_RESULTS",
                        "ATTENDANCE_REPORT", "VISITOR_COUNT", "SERVICE_COUNTS",
                        "COURSE_ACADEMIC_YEAR", "COURSE_SUMMARY"
                )) {
                    counts.put(key, snapshotService.countSnapshotsByEndpoint(key));
                }
                status.put("snapshotsByEndpoint", counts);
            }
            return ResponseEntity.ok(status);
        }

        @PostMapping("/resilience/sync")
        public ResponseEntity<Map<String, Object>> triggerResilienceSync() {
            if (resilienceSyncService == null) {
                return ResponseEntity.ok(Map.of("status", "UNAVAILABLE"));
            }
            return ResponseEntity.ok(resilienceSyncService.syncAllGlobalFeeds());
        }
    }
