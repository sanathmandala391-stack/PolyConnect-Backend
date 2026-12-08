package com.polyconnect.service;

import com.polyconnect.entity.AuditLog;
import com.polyconnect.repository.AuditLogRepository;
import com.polyconnect.security.UserPrincipal;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Append-only audit trail service. Ordinary users cannot modify or delete audit entries.
 */
@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    public AuditLogService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public AuditLog record(
        String action,
        String module,
        String entityType,
        String entityId,
        String details
    ) {
        UserPrincipal principal = null;
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof UserPrincipal up) {
            principal = up;
        }
        Long actorId = principal != null ? principal.getId() : null;
        String username = principal != null ? principal.getUsername() : "SYSTEM_AUTOMATION";
        String role = (principal != null && principal.getRole() != null) ? principal.getRole().name() : "SYSTEM";
        return recordExplicit(actorId, username, role, action, module, entityType, entityId, details);
    }

    @Transactional
    public AuditLog recordExplicit(
        Long actorId,
        String actorUsername,
        String actorRole,
        String action,
        String module,
        String entityType,
        String entityId,
        String details
    ) {
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setActorUsername(actorUsername != null ? actorUsername : "SYSTEM");
        log.setActorRole(actorRole != null ? actorRole : "SYSTEM");
        log.setAction(action);
        log.setModule(module);
        log.setEntityType(entityType);
        log.setEntityId(entityId);
        log.setDetails(details);
        log.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return auditLogRepository.save(log);
    }

    @Transactional(readOnly = true)
    public List<AuditLog> getRecentAuditLogs(String module, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        if (module != null && !module.isBlank()) {
            return auditLogRepository.findByModuleOrderByCreatedAtDesc(module.trim().toUpperCase(), PageRequest.of(0, safeLimit));
        }
        return auditLogRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, safeLimit));
    }
}
