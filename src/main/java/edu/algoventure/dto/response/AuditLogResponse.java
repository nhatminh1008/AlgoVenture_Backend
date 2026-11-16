package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    UserRole previousRole;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    UserRole requestedRole;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String source;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    AuditOutcome outcome;
}
