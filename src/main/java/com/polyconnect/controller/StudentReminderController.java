package com.polyconnect.controller;

import com.polyconnect.entity.StudentReminder;
import com.polyconnect.repository.StudentReminderRepository;
import com.polyconnect.security.TenantContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Student academic and deadline reminders API for Circular Intelligence & Deadline Reminders.
 */
@RestController
@RequestMapping("/api/student/reminders")
@PreAuthorize("hasRole('STUDENT')")
public class StudentReminderController {

    private static final Set<String> ALLOWED_CATEGORIES = Set.of(
            "EXAM", "FEE", "PRACTICAL", "SCHOLARSHIP", "CERTIFICATE", "ATTENDANCE", "GENERAL"
    );
    private static final Set<String> ALLOWED_PRIORITIES = Set.of("HIGH", "NORMAL", "LOW");

    private final StudentReminderRepository reminderRepository;

    public StudentReminderController(StudentReminderRepository reminderRepository) {
        this.reminderRepository = reminderRepository;
    }

    public record CreateReminderRequest(
            String title,
            String category,
            String dueDate,
            String priority,
            String notes
    ) {}

    @GetMapping
    public ResponseEntity<List<StudentReminder>> getMyReminders() {
        Long studentId = TenantContext.getCurrentUser().getId();
        return ResponseEntity.ok(
                reminderRepository.findByStudentIdOrderByCompletedAscDueDateAscCreatedAtDesc(studentId)
        );
    }

    @PostMapping
    public ResponseEntity<?> createReminder(@RequestBody CreateReminderRequest request) {
        if (request == null || request.title() == null || request.title().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Reminder title is required."));
        }

        Long studentId = TenantContext.getCurrentUser().getId();
        StudentReminder reminder = new StudentReminder();
        reminder.setStudentId(studentId);
        reminder.setTitle(truncate(request.title().trim(), 180));

        String category = request.category() != null ? request.category().trim().toUpperCase() : "EXAM";
        reminder.setCategory(ALLOWED_CATEGORIES.contains(category) ? category : "GENERAL");

        String priority = request.priority() != null ? request.priority().trim().toUpperCase() : "NORMAL";
        reminder.setPriority(ALLOWED_PRIORITIES.contains(priority) ? priority : "NORMAL");

        String dueDate = request.dueDate() != null ? request.dueDate().trim() : null;
        reminder.setDueDate((dueDate == null || dueDate.isEmpty()) ? null : truncate(dueDate, 20));

        String notes = request.notes() != null ? request.notes().trim() : null;
        reminder.setNotes((notes == null || notes.isEmpty()) ? null : truncate(notes, 500));

        reminder.setCompleted(false);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        reminder.setCreatedAt(now);
        reminder.setUpdatedAt(now);

        return ResponseEntity.ok(reminderRepository.save(reminder));
    }

    @PatchMapping("/{id}/toggle")
    public ResponseEntity<?> toggleReminder(@PathVariable Long id) {
        Long studentId = TenantContext.getCurrentUser().getId();
        StudentReminder reminder = reminderRepository.findByIdAndStudentId(id, studentId).orElse(null);
        if (reminder == null) {
            return ResponseEntity.notFound().build();
        }
        reminder.setCompleted(!reminder.isCompleted());
        reminder.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return ResponseEntity.ok(reminderRepository.save(reminder));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteReminder(@PathVariable Long id) {
        Long studentId = TenantContext.getCurrentUser().getId();
        StudentReminder reminder = reminderRepository.findByIdAndStudentId(id, studentId).orElse(null);
        if (reminder == null) {
            return ResponseEntity.notFound().build();
        }
        reminderRepository.delete(reminder);
        return ResponseEntity.ok(Map.of("deleted", true, "id", id));
    }

    private static String truncate(String value, int maxLen) {
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
