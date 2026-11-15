package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class AuditLogResponse {
    String action;
    String createdAt;
    String actor;
    String id;
    String actorId;
    String actorEmail;
    String targetAccountId;
    String targetAccountName;
    String targetAccountEmail;
    List<String> changedFields;
}
