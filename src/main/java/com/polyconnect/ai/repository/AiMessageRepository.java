package com.polyconnect.ai.repository;

import com.polyconnect.ai.entity.AiMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AiMessageRepository extends JpaRepository<AiMessage, Long> {
    List<AiMessage> findByConversationIdOrderByCreatedAtAsc(Long conversationId);
    List<AiMessage> findByConversationIdOrderByCreatedAtDesc(Long conversationId, Pageable pageable);
}
