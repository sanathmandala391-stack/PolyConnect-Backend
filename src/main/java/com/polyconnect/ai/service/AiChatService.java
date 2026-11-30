package com.polyconnect.ai.service;

import com.polyconnect.ai.agent.UniversalStudentAgent;
import com.polyconnect.ai.dto.AiChatRequest;
import com.polyconnect.ai.dto.AiChatResponse;
import com.polyconnect.ai.entity.AiConversation;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Service
public class AiChatService {

    private final UniversalStudentAgent universalAgent;
    private final ChatMemoryService memoryService;
    private final StudentRepository studentRepository;
    private final RagService ragService;

    public AiChatService(
            UniversalStudentAgent universalAgent,
            ChatMemoryService memoryService,
            StudentRepository studentRepository,
            RagService ragService
    ) {
        this.universalAgent = universalAgent;
        this.memoryService = memoryService;
        this.studentRepository = studentRepository;
        this.ragService = ragService;
    }

    /**
     * Executes synchronous chat query with conversation memory and tool execution.
     */
    public AiChatResponse processChat(AiChatRequest request) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        memoryService.checkAndIncrementDailyUsage(student);

        AiConversation conv = memoryService.getOrCreateConversation(request.getConversationId(), student, request.getMessage());
        memoryService.saveMessage(conv, "user", request.getMessage());

        List<Map<String, String>> contextHistory = memoryService.getRecentContextMessages(conv.getId());

        String attachmentText = null;
        if (request.getBase64Attachment() != null && !request.getBase64Attachment().isBlank()) {
            attachmentText = ragService.extractDocumentText(request.getBase64Attachment());
        }

        UniversalStudentAgent.AgentResponse agentRes = universalAgent.execute(request.getMessage(), attachmentText, contextHistory);
        memoryService.saveMessage(conv, "assistant", agentRes.replyText());

        return new AiChatResponse(conv.getId(), agentRes.replyText(), agentRes.toolsInvoked());
    }

    /**
     * Executes progressive response streaming via Server-Sent Events (SSE).
     */
    public void streamChat(AiChatRequest request, SseEmitter emitter) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        memoryService.checkAndIncrementDailyUsage(student);

        AiConversation conv = memoryService.getOrCreateConversation(request.getConversationId(), student, request.getMessage());
        memoryService.saveMessage(conv, "user", request.getMessage());

        List<Map<String, String>> contextHistory = memoryService.getRecentContextMessages(conv.getId());

        String attachmentText = null;
        if (request.getBase64Attachment() != null && !request.getBase64Attachment().isBlank()) {
            attachmentText = ragService.extractDocumentText(request.getBase64Attachment());
        }
        final String finalAttachmentText = attachmentText;

        CompletableFuture.runAsync(() -> {
            try {
                // Send initial metadata event with conversationId
                emitter.send(SseEmitter.event()
                        .name("meta")
                        .data(Map.of("conversationId", conv.getId())));

                UniversalStudentAgent.AgentResponse agentRes = universalAgent.execute(request.getMessage(), finalAttachmentText, contextHistory);
                String fullText = agentRes.replyText();

                // Stream the response smoothly in small tokens / chunks
                int chunkSize = 20;
                for (int i = 0; i < fullText.length(); i += chunkSize) {
                    int end = Math.min(i + chunkSize, fullText.length());
                    String token = fullText.substring(i, end);
                    emitter.send(SseEmitter.event()
                            .name("token")
                            .data(token));
                    try {
                        Thread.sleep(15); // Smooth natural typing pace
                    } catch (InterruptedException ignore) {}
                }

                // Send completion event
                emitter.send(SseEmitter.event()
                        .name("done")
                        .data(Map.of(
                            "conversationId", conv.getId(),
                            "toolsInvoked", agentRes.toolsInvoked()
                        )));

                memoryService.saveMessage(conv, "assistant", fullText);
                emitter.complete();
            } catch (Exception ex) {
                try {
                    emitter.send(SseEmitter.event().name("error").data(ex.getMessage()));
                } catch (IOException ignore) {}
                emitter.completeWithError(ex);
            }
        });
    }
}
