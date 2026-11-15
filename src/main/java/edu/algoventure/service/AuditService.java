package edu.algoventure.service;

import java.util.List;

public interface AuditService {
    void log(String actorId, String action);

    void logAccountChange(String actorId, String action, String targetId, List<String> changedFields);
}
