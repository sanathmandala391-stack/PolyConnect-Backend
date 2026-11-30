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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ChatMemoryService {

    private final AiConversationRepository conversationRepository;
    private final AiMessageRepository messageRepository;
    private final AiUsageDailyRepository usageDailyRepository;

    private static final int MAX_CONTEXT_MESSAGES = 10;
    private static final int DEFAULT_MAX_DAILY_QUOTA = 150;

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
     * Rate-limits AI queries per student per day to prevent abuse and quota exhaustion.
     */
    @Transactional
    public void checkAndIncrementDailyUsage(Student student) {
        LocalDate today = LocalDate.now();
        AiUsageDaily usage = usageDailyRepository.findByStudentIdAndUsageDate(student.getId(), today)
                .orElseGet(() -> new AiUsageDaily(student, today));

        if (usage.getRequestCount() >= DEFAULT_MAX_DAILY_QUOTA) {
            throw new IllegalStateException("Daily AI quota reached (" + DEFAULT_MAX_DAILY_QUOTA + " queries). Quota resets at midnight.");
        }

        usage.incrementRequestCount();
        usageDailyRepository.save(usage);
    }

    @Transactional
    public AiConversation getOrCreateConversation(Long conversationId, Student student, String firstMessage) {
        if (conversationId != null) {
            return conversationRepository.findByIdAndStudentId(conversationId, student.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Conversation not found or access denied: " + conversationId));
        }

        String title = (firstMessage != null && !firstMessage.isBlank())
                ? (firstMessage.length() > 45 ? firstMessage.substring(0, 42) + "..." : firstMessage)
                : "New Academic Chat";

        AiConversation conv = new AiConversation(student, title);
        return conversationRepository.save(conv);
    }

    @Transactional
    public AiMessage saveMessage(AiConversation conversation, String role, String content) {
        AiMessage message = new AiMessage(conversation, role, content);
        AiMessage saved = messageRepository.save(message);

        conversation.setUpdatedAt(LocalDateTime.now());
        conversationRepository.save(conversation);
        return saved;
    }

    /**
     * Loads recent context messages for the agent prompt.
     */
    @Transactional(readOnly = true)
    public List<Map<String, String>> getRecentContextMessages(Long conversationId) {
        List<AiMessage> allMessages = messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
        int start = Math.max(0, allMessages.size() - MAX_CONTEXT_MESSAGES);
        List<AiMessage> subset = allMessages.subList(start, allMessages.size());

        List<Map<String, String>> context = new ArrayList<>();
        for (AiMessage m : subset) {
            context.add(Map.of(
                "role", m.getRole(),
                "content", m.getContent()
            ));
        }
        return context;
    }

    @Transactional(readOnly = true)
    public List<ConversationDto> getStudentConversations(Long studentId) {
        List<AiConversation> list = conversationRepository.findByStudentIdOrderByUpdatedAtDesc(studentId);
        return list.stream().map(c -> new ConversationDto(
            c.getId(),
            c.getTitle(),
            c.getCreatedAt(),
            c.getUpdatedAt(),
            c.getMessages() != null ? c.getMessages().size() : 0
        )).toList();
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
