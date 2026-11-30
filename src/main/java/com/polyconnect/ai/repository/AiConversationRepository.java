package com.polyconnect.ai.repository;

import com.polyconnect.ai.entity.AiConversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AiConversationRepository extends JpaRepository<AiConversation, Long> {
    List<AiConversation> findByStudentIdOrderByUpdatedAtDesc(Long studentId);
    Optional<AiConversation> findByIdAndStudentId(Long id, Long studentId);
    void deleteByIdAndStudentId(Long id, Long studentId);
}
