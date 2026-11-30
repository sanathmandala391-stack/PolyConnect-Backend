package com.polyconnect.ai.repository;

import com.polyconnect.ai.entity.AiUsageDaily;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Optional;

@Repository
public interface AiUsageDailyRepository extends JpaRepository<AiUsageDaily, Long> {
    Optional<AiUsageDaily> findByStudentIdAndUsageDate(Long studentId, LocalDate usageDate);
}
