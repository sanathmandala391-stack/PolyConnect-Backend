package com.polyconnect.ai.controller;

import com.polyconnect.ai.dto.AiChatRequest;
import com.polyconnect.ai.dto.AiChatResponse;
import com.polyconnect.ai.dto.ConversationDto;
import com.polyconnect.ai.dto.MessageDto;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.ai.service.AiChatService;
import com.polyconnect.ai.service.ChatMemoryService;
import com.polyconnect.ai.tools.AttendanceTools;
import com.polyconnect.ai.tools.NotificationTools;
import com.polyconnect.ai.tools.ResultTools;
import com.polyconnect.ai.tools.StudentProfileTools;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.CertificateApplicationRepository;
import com.polyconnect.repository.StudentRepository;
import com.polyconnect.service.AnnouncementService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
@PreAuthorize("hasRole('STUDENT')")
public class AiChatController {

    private final AiChatService aiChatService;
    private final ChatMemoryService memoryService;
    private final StudentRepository studentRepository;
    private final AttendanceTools attendanceTools;
    private final ResultTools resultTools;
    private final NotificationTools notificationTools;
    private final StudentProfileTools profileTools;
    private final AnnouncementService announcementService;
    private final CertificateApplicationRepository certificateRepo;
    private final RagService ragService;

    public AiChatController(
            AiChatService aiChatService,
            ChatMemoryService memoryService,
            StudentRepository studentRepository,
            AttendanceTools attendanceTools,
            ResultTools resultTools,
            NotificationTools notificationTools,
            StudentProfileTools profileTools,
            AnnouncementService announcementService,
            CertificateApplicationRepository certificateRepo,
            RagService ragService
    ) {
        this.aiChatService = aiChatService;
        this.memoryService = memoryService;
        this.studentRepository = studentRepository;
        this.attendanceTools = attendanceTools;
        this.resultTools = resultTools;
        this.notificationTools = notificationTools;
        this.profileTools = profileTools;
        this.announcementService = announcementService;
        this.certificateRepo = certificateRepo;
        this.ragService = ragService;
    }

    @PostMapping("/chat")
    public ResponseEntity<AiChatResponse> chat(@RequestBody AiChatRequest request) {
        return ResponseEntity.ok(aiChatService.processChat(request));
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@RequestBody AiChatRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L);
        aiChatService.streamChat(request, emitter);
        return emitter;
    }

    @GetMapping("/conversations")
    public ResponseEntity<List<ConversationDto>> getConversations() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(memoryService.getStudentConversations(student.getId()));
    }

    @GetMapping("/conversations/{id}")
    public ResponseEntity<List<MessageDto>> getConversationMessages(@PathVariable("id") Long id) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(memoryService.getConversationMessages(id, student.getId()));
    }

    @DeleteMapping("/conversations/{id}")
    public ResponseEntity<Map<String, String>> deleteConversation(@PathVariable("id") Long id) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        memoryService.deleteConversation(id, student.getId());
        return ResponseEntity.ok(Map.of("message", "Conversation deleted successfully."));
    }

    /**
     * Single-call SBTET student snapshot so the frontend helpdesk can store live circulars,
     * notifications, announcements, attendance, results, and certificate status in localStorage.
     */
    @GetMapping("/snapshot")
    public ResponseEntity<Map<String, Object>> getStudentSbtetSnapshot() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        StudentContext.setScopedStudent(student);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("fetchedAt", Instant.now().toString());
        snapshot.put("pin", student.getPin());
        try {
            snapshot.put("profile", profileTools.getMyProfile());
        } catch (Exception ignored) {}
        try {
            snapshot.put("attendance", attendanceTools.getMyAttendance());
            snapshot.put("attendanceTarget75", attendanceTools.calculateAttendanceTarget(75));
        } catch (Exception ignored) {}
        try {
            snapshot.put("results", resultTools.getMyConsolidatedResults());
        } catch (Exception ignored) {}
        try {
            snapshot.put("notifications", notificationTools.getMyNotifications());
        } catch (Exception ignored) {}
        try {
            snapshot.put("circulars", notificationTools.searchSbtetCirculars(""));
        } catch (Exception ignored) {}
        try {
            var list = announcementService.getPublicAnnouncements().stream().limit(10).map(a -> Map.of(
                "title", a.getTitle() != null ? a.getTitle() : "",
                "content", a.getContent() != null ? a.getContent() : "",
                "priority", a.getPriority() != null ? a.getPriority() : "NORMAL",
                "date", a.getPublishedAt() != null ? a.getPublishedAt().toLocalDate().toString() : ""
            )).toList();
            snapshot.put("announcements", list);
        } catch (Exception ignored) {}
        try {
            var certs = certificateRepo.findByStudentIdWithDetails(student.getId()).stream().limit(5).map(c -> Map.of(
                "applicationNumber", c.getApplicationNumber() != null ? c.getApplicationNumber() : "",
                "certificateType", c.getCertificateType() != null ? c.getCertificateType() : "",
                "status", c.getStatus() != null ? c.getStatus().name() : "",
                "purpose", c.getPurpose() != null ? c.getPurpose() : "",
                "collectionLocation", c.getCollectionLocation() != null ? c.getCollectionLocation() : ""
            )).toList();
            snapshot.put("certificates", certs);
        } catch (Exception ignored) {}
        try {
            snapshot.put("ruleChunks", ragService.getOfficialRuleChunks());
        } catch (Exception ignored) {}
        StudentContext.clearScopedStudent();
        return ResponseEntity.ok(snapshot);
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getAiStatus() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(Map.of(
            "status", "ONLINE",
            "assistant", "SBTET Telangana Student Helpdesk",
            "authenticatedStudentPin", student.getPin(),
            "studentName", student.getFullName(),
            "college", student.getCollege() != null ? student.getCollege().getName() : "SBTET Polytechnic",
            "role", "STUDENT"
        ));
    }
}
