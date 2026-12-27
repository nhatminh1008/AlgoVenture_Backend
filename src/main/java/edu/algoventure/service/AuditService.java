package edu.algoventure.service;

import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import java.util.List;

public interface AuditService {
    void log(String actorId, String action);

    void logConfiguration(String actorId, String action, String key, List<String> changes);

    void logAccountChange(String actorId, String action, String targetId, List<String> changedFields);
    void logRoleChange(String actorId, String targetId, UserRole previousRole, UserRole requestedRole,
                       AuditOutcome outcome);
}
