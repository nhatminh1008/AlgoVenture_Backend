package edu.algoventure.service.impl;

import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import edu.algoventure.model.AuditEvent;
import edu.algoventure.repository.AuditEventRepository;
import edu.algoventure.service.AuditService;

import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Persists audit metadata in the caller's transaction.
 */
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {
    private final AuditEventRepository auditEvents;

    public void log(String actorId, String action) {
        auditEvents.save(new AuditEvent(UUID.randomUUID().toString(), actorId, action));
    }

    @Override
    public void logConfiguration(String actorId, String action, String key, List<String> changes) {
        var fields = new java.util.ArrayList<String>();
        fields.add("id=" + key);
        fields.addAll(changes);
        auditEvents.save(new AuditEvent(UUID.randomUUID().toString(), actorId, action, null, String.join(",", fields)));
    }

    public void logAccountChange(String actorId, String action, String targetId, List<String> changedFields) {
        auditEvents.save(new AuditEvent(UUID.randomUUID().toString(), actorId, action, targetId,
                changedFields.isEmpty() ? null : String.join(",", changedFields)));
    }

    public void logRoleChange(String actorId, String targetId, UserRole previousRole, UserRole requestedRole,
                              AuditOutcome outcome) {
        auditEvents.save(AuditEvent.roleChange(UUID.randomUUID().toString(), actorId, targetId, previousRole,
                requestedRole, outcome));
    }
}
