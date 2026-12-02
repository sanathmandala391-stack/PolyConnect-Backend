package com.polyconnect.ai.repository;

import com.polyconnect.ai.dto.ConversationDto;
import com.polyconnect.ai.entity.AiConversation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AiConversationRepository extends JpaRepository<AiConversation, Long> {
    List<AiConversation> findByStudentIdOrderByUpdatedAtDesc(Long studentId);
    Optional<AiConversation> findByIdAndStudentId(Long id, Long studentId);
    void deleteByIdAndStudentId(Long id, Long studentId);

    /**
     * Single-query projection avoiding N+1 lazy collection loading of AiMessage MEDIUMTEXT rows.
     */
    @Query("""
        SELECT new com.polyconnect.ai.dto.ConversationDto(
            c.id,
            c.title,
            c.createdAt,
            c.updatedAt,
            CAST(COUNT(m.id) AS int)
        )
        FROM AiConversation c
        LEFT JOIN c.messages m
        WHERE c.student.id = :studentId
        GROUP BY c.id, c.title, c.createdAt, c.updatedAt
        ORDER BY c.updatedAt DESC
    """)
    List<ConversationDto> findConversationSummariesByStudentId(@Param("studentId") Long studentId, Pageable pageable);
}
