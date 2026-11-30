package com.polyconnect.ai.repository;

import com.polyconnect.ai.entity.AiActionAudit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AiActionAuditRepository extends JpaRepository<AiActionAudit, Long> {
    List<AiActionAudit> findByStudentIdOrderByCreatedAtDesc(Long studentId);
}
