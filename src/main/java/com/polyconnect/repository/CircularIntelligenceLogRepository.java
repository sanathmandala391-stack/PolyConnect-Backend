package com.polyconnect.repository;

import com.polyconnect.entity.CircularIntelligenceLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CircularIntelligenceLogRepository extends JpaRepository<CircularIntelligenceLog, Long> {
    boolean existsByCircularUid(String circularUid);
    Optional<CircularIntelligenceLog> findByCircularUid(String circularUid);
    List<CircularIntelligenceLog> findAllByOrderByProcessedAtDesc(Pageable pageable);
}
