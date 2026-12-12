package com.polyconnect.ai.service;

import com.polyconnect.ai.agent.UniversalStudentAgent;
import com.polyconnect.ai.dto.AiChatRequest;
import com.polyconnect.ai.dto.AiChatResponse;
import com.polyconnect.ai.rag.RagService;
import com.polyconnect.ai.security.StudentContext;
import com.polyconnect.entity.Student;
import com.polyconnect.repository.StudentRepository;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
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
     * Executes synchronous chat query with 1-shot transaction prep and request-scoped Student reuse.
     */
    public AiChatResponse processChat(AiChatRequest request) {
        try {
            Student student = StudentContext.getAuthenticatedStudent(studentRepository);
            boolean isStateless = Boolean.TRUE.equals(request.getStateless());

            String attachmentText = null;
            if (request.getBase64Attachment() != null && !request.getBase64Attachment().isBlank()) {
                attachmentText = ragService.extractDocumentText(request.getBase64Attachment());
            }

            if (isStateless) {
                memoryService.checkAndIncrementQuota(student);
                List<Map<String, String>> effectiveHistory =
                        (request.getRecentMessages() != null && !request.getRecentMessages().isEmpty())
                                ? sanitizeRecentMessages(request.getRecentMessages())
                                : List.of();
                UniversalStudentAgent.AgentResponse agentRes = universalAgent.execute(
                        request.getMessage(), attachmentText, effectiveHistory
                );
                return new AiChatResponse(null, agentRes.replyText(), agentRes.toolsInvoked());
            }

            ChatMemoryService.PreparedChatTurn turn = memoryService.prepareChatTurn(
                request.getConversationId(), student, request.getMessage()
            );

            List<Map<String, String>> effectiveHistory = turn.contextHistory();
            if ((effectiveHistory == null || effectiveHistory.isEmpty())
                    && request.getRecentMessages() != null && !request.getRecentMessages().isEmpty()) {
                effectiveHistory = sanitizeRecentMessages(request.getRecentMessages());
            }

            UniversalStudentAgent.AgentResponse agentRes = universalAgent.execute(
                request.getMessage(), attachmentText, effectiveHistory
            );
            memoryService.saveAssistantReply(turn.conversation().getId(), agentRes.replyText());

            return new AiChatResponse(turn.conversation().getId(), agentRes.replyText(), agentRes.toolsInvoked());
        } finally {
            StudentContext.clearScopedStudent();
        }
    }

    /**
     * Executes progressive response streaming via Server-Sent Events (SSE) with SecurityContext + StudentContext propagation.
     */
    public void streamChat(AiChatRequest request, SseEmitter emitter) {
        Student student = StudentContext.getAuthenticatedStudent(studentRepository);
        ChatMemoryService.PreparedChatTurn turn = memoryService.prepareChatTurn(
            request.getConversationId(), student, request.getMessage()
        );
        Long conversationId = turn.conversation().getId();
        List<Map<String, String>> contextHistory = turn.contextHistory();
        SecurityContext parentSecurity = SecurityContextHolder.getContext();

        String attachmentText = null;
        if (request.getBase64Attachment() != null && !request.getBase64Attachment().isBlank()) {
            attachmentText = ragService.extractDocumentText(request.getBase64Attachment());
        }
        final String finalAttachmentText = attachmentText;

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(parentSecurity);
            StudentContext.setScopedStudent(student);
            try {
                emitter.send(SseEmitter.event()
                        .name("meta")
                        .data(Map.of("conversationId", conversationId)));

                List<Map<String, String>> effectiveHistory = contextHistory;
                if ((effectiveHistory == null || effectiveHistory.isEmpty())
                        && request.getRecentMessages() != null && !request.getRecentMessages().isEmpty()) {
                    effectiveHistory = sanitizeRecentMessages(request.getRecentMessages());
                }

                UniversalStudentAgent.AgentResponse agentRes = universalAgent.execute(
                    request.getMessage(), finalAttachmentText, effectiveHistory
                );
                String fullText = agentRes.replyText();

                // Stream progressively immediately with zero artificial sleep delay
                int chunkSize = 80;
                for (int i = 0; i < fullText.length(); i += chunkSize) {
                    int end = Math.min(i + chunkSize, fullText.length());
                    emitter.send(SseEmitter.event()
                            .name("token")
                            .data(fullText.substring(i, end)));
                }

                memoryService.saveAssistantReply(conversationId, fullText);

                emitter.send(SseEmitter.event()
                        .name("done")
                        .data(Map.of(
                            "conversationId", conversationId,
                            "toolsInvoked", agentRes.toolsInvoked()
                        )));
                emitter.complete();
            } catch (Exception ex) {
                try {
                    emitter.send(SseEmitter.event().name("error").data(ex.getMessage() != null ? ex.getMessage() : "Error"));
                } catch (IOException ignore) {}
                emitter.completeWithError(ex);
            } finally {
                StudentContext.clearScopedStudent();
                SecurityContextHolder.clearContext();
            }
        });
    }

    private List<Map<String, String>> sanitizeRecentMessages(List<Map<String, String>> raw) {
        java.util.List<Map<String, String>> clean = new java.util.ArrayList<>();
        int start = Math.max(0, raw.size() - 6);
        for (int i = start; i < raw.size(); i++) {
            Map<String, String> item = raw.get(i);
            if (item == null) continue;
            String role = item.get("role");
            String content = item.get("content");
            if (content == null || content.isBlank()) continue;
            clean.add(Map.of(
                "role", "user".equalsIgnoreCase(role) ? "user" : "assistant",
                "content", content.length() > 400 ? content.substring(0, 400) : content
            ));
        }
        return clean;
    }
}
