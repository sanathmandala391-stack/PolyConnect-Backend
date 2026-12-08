package com.polyconnect.repository;

import com.polyconnect.entity.AutomationExecutionLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AutomationExecutionLogRepository extends JpaRepository<AutomationExecutionLog, Long> {
    List<AutomationExecutionLog> findAllByOrderByStartedAtDesc(Pageable pageable);
    List<AutomationExecutionLog> findByJobCodeOrderByStartedAtDesc(String jobCode, Pageable pageable);
}
