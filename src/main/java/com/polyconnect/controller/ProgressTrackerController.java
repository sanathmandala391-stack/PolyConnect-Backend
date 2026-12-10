package com.polyconnect.controller;

import com.polyconnect.entity.Student;
import com.polyconnect.entity.StudentSyllabusProgress;
import com.polyconnect.exception.ResourceNotFoundException;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.repository.StudentSyllabusProgressRepository;
import com.polyconnect.security.TenantContext;
import com.polyconnect.service.DiplomaProgressService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

@RestController
@RequestMapping("/api/student/progress-tracker")
@PreAuthorize("hasRole('STUDENT')")
public class ProgressTrackerController {

    private static final Set<String> ALLOWED_STATUSES = Set.of(
            "NOT_STARTED", "IN_PROGRESS", "COMPLETED", "NEEDS_REVISION"
    );

    private final StudentSyllabusProgressRepository progressRepository;
    private final DiplomaProgressService diplomaProgressService;
    private final StudentRepository studentRepository;

    @Autowired
    public ProgressTrackerController(
            StudentSyllabusProgressRepository progressRepository,
            DiplomaProgressService diplomaProgressService,
            StudentRepository studentRepository
    ) {
        this.progressRepository = progressRepository;
        this.diplomaProgressService = diplomaProgressService;
        this.studentRepository = studentRepository;
    }

    public ProgressTrackerController(StudentSyllabusProgressRepository progressRepository) {
        this(progressRepository, null, null);
    }

    public record CreateProgressRequest(
            String schemeCode,
            String semester,
            String subjectCode,
            String subjectName,
            String chapterName,
            String status,
            String notes
    ) {}

    public record UpdateProgressRequest(String status, String notes) {}

    @GetMapping("/diploma")
    public ResponseEntity<Map<String, Object>> getDiplomaProgress(
            @RequestParam(defaultValue = "false") boolean forceSync
    ) {
        Long studentId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));
        return ResponseEntity.ok(diplomaProgressService.getOrSyncDiplomaProgress(student, forceSync));
    }

    @PostMapping("/diploma/sync")
    public ResponseEntity<Map<String, Object>> syncDiplomaProgress() {
        Long studentId = TenantContext.getCurrentUser().getId();
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record not found."));
        return ResponseEntity.ok(diplomaProgressService.getOrSyncDiplomaProgress(student, true));
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getMyProgress() {
        Long studentId = TenantContext.getCurrentUser().getId();
        List<StudentSyllabusProgress> items =
                progressRepository.findByStudentIdOrderBySemesterAscSubjectCodeAsc(studentId);

        long completed = items.stream().filter(i -> "COMPLETED".equals(i.getStatus())).count();
        long inProgress = items.stream().filter(i -> "IN_PROGRESS".equals(i.getStatus())).count();
        long needsRevision = items.stream().filter(i -> "NEEDS_REVISION".equals(i.getStatus())).count();
        long notStarted = items.stream().filter(i -> "NOT_STARTED".equals(i.getStatus())).count();
        int pct = items.isEmpty() ? 0 : (int) Math.round((completed * 100.0) / items.size());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalChapters", items.size());
        summary.put("completed", completed);
        summary.put("inProgress", inProgress);
        summary.put("needsRevision", needsRevision);
        summary.put("notStarted", notStarted);
        summary.put("completionPercentage", pct);

        return ResponseEntity.ok(Map.of(
                "summary", summary,
                "items", items
        ));
    }

    @PostMapping
    public ResponseEntity<?> addChapter(@RequestBody CreateProgressRequest req) {
        if (req == null || req.subjectName() == null || req.subjectName().isBlank()
                || req.chapterName() == null || req.chapterName().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Subject name and chapter/unit name are required."));
        }

        Long studentId = TenantContext.getCurrentUser().getId();
        StudentSyllabusProgress item = new StudentSyllabusProgress();
        item.setStudentId(studentId);
        item.setSchemeCode(req.schemeCode() != null && !req.schemeCode().isBlank() ? truncate(req.schemeCode().trim(), 20) : "C21");
        item.setSemester(req.semester() != null && !req.semester().isBlank() ? truncate(req.semester().trim(), 20) : "CURRENT");
        item.setSubjectCode(req.subjectCode() != null && !req.subjectCode().isBlank() ? truncate(req.subjectCode().trim().toUpperCase(), 40) : "SUB");
        item.setSubjectName(truncate(req.subjectName().trim(), 180));
        item.setChapterName(truncate(req.chapterName().trim(), 200));

        String status = req.status() != null ? req.status().trim().toUpperCase() : "NOT_STARTED";
        item.setStatus(ALLOWED_STATUSES.contains(status) ? status : "NOT_STARTED");
        item.setNotes(req.notes() != null && !req.notes().isBlank() ? truncate(req.notes().trim(), 500) : null);
        item.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));

        return ResponseEntity.ok(progressRepository.save(item));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> updateChapter(@PathVariable Long id, @RequestBody UpdateProgressRequest req) {
        Long studentId = TenantContext.getCurrentUser().getId();
        StudentSyllabusProgress item = progressRepository.findByIdAndStudentId(id, studentId).orElse(null);
        if (item == null) {
            return ResponseEntity.notFound().build();
        }
        if (req.status() != null) {
            String next = req.status().trim().toUpperCase();
            if (!ALLOWED_STATUSES.contains(next)) {
                return ResponseEntity.badRequest().body(Map.of("message", "Invalid chapter status."));
            }
            item.setStatus(next);
        }
        if (req.notes() != null) {
            item.setNotes(req.notes().isBlank() ? null : truncate(req.notes().trim(), 500));
        }
        item.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return ResponseEntity.ok(progressRepository.save(item));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteChapter(@PathVariable Long id) {
        Long studentId = TenantContext.getCurrentUser().getId();
        StudentSyllabusProgress item = progressRepository.findByIdAndStudentId(id, studentId).orElse(null);
        if (item == null) {
            return ResponseEntity.notFound().build();
        }
        progressRepository.delete(item);
        return ResponseEntity.ok(Map.of("deleted", true, "id", id));
    }

    private static String truncate(String val, int max) {
        return val.length() <= max ? val : val.substring(0, max);
    }
}
