package com.polyconnect.repository;

import com.polyconnect.entity.NotificationOutbox;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {
    long countByStatus(String status);
    List<NotificationOutbox> findAllByOrderByCreatedAtDesc(Pageable pageable);
    List<NotificationOutbox> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);
    boolean existsByUserIdAndChannelAndDedupKey(Long userId, String channel, String dedupKey);
}
