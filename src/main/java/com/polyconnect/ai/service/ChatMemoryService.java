package com.polyconnect.ai.service;

import com.polyconnect.ai.dto.ConversationDto;
import com.polyconnect.ai.dto.MessageDto;
import com.polyconnect.ai.entity.AiConversation;
import com.polyconnect.ai.entity.AiMessage;
import com.polyconnect.ai.entity.AiUsageDaily;
import com.polyconnect.ai.repository.AiConversationRepository;
import com.polyconnect.ai.repository.AiMessageRepository;
import com.polyconnect.ai.repository.AiUsageDailyRepository;
import com.polyconnect.entity.Student;
import com.polyconnect.exception.ResourceNotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Service
public class ChatMemoryService {

    private final AiConversationRepository conversationRepository;
    private final AiMessageRepository messageRepository;
    private final AiUsageDailyRepository usageDailyRepository;

    private static final int MAX_CONTEXT_MESSAGES = 8;
    private static final int DEFAULT_MAX_DAILY_QUOTA = 150;

    public record PreparedChatTurn(AiConversation conversation, List<Map<String, String>> contextHistory) {}

    public ChatMemoryService(
            AiConversationRepository conversationRepository,
            AiMessageRepository messageRepository,
            AiUsageDailyRepository usageDailyRepository
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.usageDailyRepository = usageDailyRepository;
    }

    /**
     * Checks and increments daily AI quota without storing any conversation session or messages.
     */
    @Transactional
    public void checkAndIncrementQuota(Student student) {
        LocalDate today = LocalDate.now();
        AiUsageDaily usage = usageDailyRepository.findByStudentIdAndUsageDate(student.getId(), today)
                .orElseGet(() -> new AiUsageDaily(student, today));

        if (usage.getRequestCount() >= DEFAULT_MAX_DAILY_QUOTA) {
            throw new IllegalStateException("Daily AI quota reached (" + DEFAULT_MAX_DAILY_QUOTA + " queries). Quota resets at midnight.");
        }
        usage.incrementRequestCount();
        usageDailyRepository.save(usage);
    }

    /**
     * Combines quota check, conversation lookup/create, history fetch (LIMIT 8), and user message persistence
     * inside ONE single DB transaction to eliminate 5+ redundant remote DB round-trips per chat message.
     */
    @Transactional
    public PreparedChatTurn prepareChatTurn(Long conversationId, Student student, String userMessage) {
        // 1. Check & increment daily quota
        checkAndIncrementQuota(student);

        // 2. Get or create conversation
        boolean isNewConversation = (conversationId == null);
        AiConversation conv;
        List<Map<String, String>> contextHistory = new ArrayList<>();

        if (!isNewConversation) {
            conv = conversationRepository.findByIdAndStudentId(conversationId, student.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Conversation not found or access denied: " + conversationId));

            // Fetch ONLY the latest MAX_CONTEXT_MESSAGES instead of loading the full message history
            List<AiMessage> recentDesc = messageRepository.findByConversationIdOrderByCreatedAtDesc(
                    conv.getId(), PageRequest.of(0, MAX_CONTEXT_MESSAGES));
            Collections.reverse(recentDesc);
            for (AiMessage m : recentDesc) {
                contextHistory.add(Map.of("role", m.getRole(), "content", m.getContent()));
            }
        } else {
            String title = (userMessage != null && !userMessage.isBlank())
                    ? (userMessage.length() > 45 ? userMessage.substring(0, 42) + "..." : userMessage)
                    : "New Academic Chat";
            conv = conversationRepository.save(new AiConversation(student, title));
        }

        // 3. Persist current user message
        messageRepository.save(new AiMessage(conv, "user", userMessage));
        return new PreparedChatTurn(conv, contextHistory);
    }

    @Transactional
    public AiMessage saveAssistantReply(Long conversationId, String content) {
        AiConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found: " + conversationId));
        AiMessage saved = messageRepository.save(new AiMessage(conv, "assistant", content));
        conv.setUpdatedAt(LocalDateTime.now());
        conversationRepository.save(conv);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ConversationDto> getStudentConversations(Long studentId) {
        return conversationRepository.findConversationSummariesByStudentId(studentId, PageRequest.of(0, 30));
    }

    @Transactional(readOnly = true)
    public List<MessageDto> getConversationMessages(Long conversationId, Long studentId) {
        AiConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found: " + conversationId));

        if (!conv.getStudent().getId().equals(studentId)) {
            throw new AccessDeniedException("Access denied: You do not own this conversation.");
        }

        List<AiMessage> messages = messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
        return messages.stream().map(m -> new MessageDto(
            m.getId(),
            m.getRole(),
            m.getContent(),
            m.getCreatedAt()
        )).toList();
    }

    @Transactional
    public void deleteConversation(Long conversationId, Long studentId) {
        AiConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found: " + conversationId));

        if (!conv.getStudent().getId().equals(studentId)) {
            throw new AccessDeniedException("Access denied: You cannot delete another student's conversation.");
        }

        conversationRepository.delete(conv);
    }
}
