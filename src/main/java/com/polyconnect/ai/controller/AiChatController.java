package com.polyconnect.ai.controller;

import com.polyconnect.ai.dto.AiChatRequest;
import com.polyconnect.ai.dto.AiChatResponse;
import com.polyconnect.ai.dto.ConversationDto;
import com.polyconnect.ai.dto.MessageDto;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.ai.service.AiChatService;
import com.polyconnect.ai.service.ChatMemoryService;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
@PreAuthorize("hasRole('STUDENT')")
public class AiChatController {

    private final AiChatService aiChatService;
    private final ChatMemoryService memoryService;
    private final StudentRepository studentRepository;

    public AiChatController(
            AiChatService aiChatService,
            ChatMemoryService memoryService,
            StudentRepository studentRepository
    ) {
        this.aiChatService = aiChatService;
        this.memoryService = memoryService;
        this.studentRepository = studentRepository;
    }

    /**
     * Submit an AI query and receive a complete response.
     */
    @PostMapping("/chat")
    public ResponseEntity<AiChatResponse> chat(@RequestBody AiChatRequest request) {
        return ResponseEntity.ok(aiChatService.processChat(request));
    }

    /**
     * Submit an AI query and stream the response progressively token-by-token via SSE.
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@RequestBody AiChatRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L); // 2 minute timeout
        aiChatService.streamChat(request, emitter);
        return emitter;
    }

    /**
     * Retrieves all saved conversations for the authenticated student.
     */
    @GetMapping("/conversations")
    public ResponseEntity<List<ConversationDto>> getConversations() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(memoryService.getStudentConversations(student.getId()));
    }

    /**
     * Retrieves message history for a specific conversation owned by the student.
     */
    @GetMapping("/conversations/{id}")
    public ResponseEntity<List<MessageDto>> getConversationMessages(@PathVariable("id") Long id) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(memoryService.getConversationMessages(id, student.getId()));
    }

    /**
     * Deletes a conversation owned by the student.
     */
    @DeleteMapping("/conversations/{id}")
    public ResponseEntity<Map<String, String>> deleteConversation(@PathVariable("id") Long id) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        memoryService.deleteConversation(id, student.getId());
        return ResponseEntity.ok(Map.of("message", "Conversation deleted successfully."));
    }

    /**
     * Health check and service status indicator for the AI assistant.
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getAiStatus() {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        return ResponseEntity.ok(Map.of(
            "status", "ONLINE",
            "assistant", "POLYCONNECT Universal AI Student Assistant",
            "authenticatedStudentPin", student.getPin(),
            "studentName", student.getFullName(),
            "college", student.getCollege() != null ? student.getCollege().getName() : "SBTET Polytechnic",
            "role", "STUDENT"
        ));
    }
}
