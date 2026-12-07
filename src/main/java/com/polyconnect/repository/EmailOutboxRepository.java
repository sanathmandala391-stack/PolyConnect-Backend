package com.polyconnect.repository;

import com.polyconnect.entity.EmailOutbox;
import com.polyconnect.entity.EmailOutboxStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, Long> {

    @Query("""
        SELECT e.id FROM EmailOutbox e
        WHERE e.status = :status AND e.nextRetryAt <= :now
        ORDER BY e.nextRetryAt ASC, e.id ASC
        """)
    List<Long> findDueIds(
        @Param("status") EmailOutboxStatus status,
        @Param("now") LocalDateTime now,
        Pageable pageable
    );

    @Modifying
    @Query("""
        UPDATE EmailOutbox e
        SET e.status = com.polyconnect.entity.EmailOutboxStatus.PROCESSING,
            e.updatedAt = :now
        WHERE e.id = :id
          AND e.status = com.polyconnect.entity.EmailOutboxStatus.PENDING
          AND e.nextRetryAt <= :now
        """)
    int claimPendingJob(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying
    @Query("""
        UPDATE EmailOutbox e
        SET e.status = com.polyconnect.entity.EmailOutboxStatus.PENDING,
            e.updatedAt = :now,
            e.lastError = 'Recovered stale PROCESSING lock after timeout'
        WHERE e.status = com.polyconnect.entity.EmailOutboxStatus.PROCESSING
          AND e.updatedAt < :staleBefore
        """)
    int recoverStaleProcessingJobs(@Param("staleBefore") LocalDateTime staleBefore, @Param("now") LocalDateTime now);

    long countByStatus(EmailOutboxStatus status);

    List<EmailOutbox> findByStatusOrderByCreatedAtDesc(EmailOutboxStatus status, Pageable pageable);

    List<EmailOutbox> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
