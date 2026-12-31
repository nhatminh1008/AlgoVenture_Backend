package edu.algoventure.model;

import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Internal audit trail mapping; never serialized as an API response directly.
 */
@Entity
@Table(name = "audit_events")
public class AuditEvent {
    @Id
    @Column(name = "id", nullable = false, length = 36)
    private String id;

    @Column(name = "actor_id", length = 36)
    private String actorId;

    @Column(name = "action", nullable = false, length = 100)
    private String action;

    @Column(name = "target_account_id", length = 36)
    private String targetAccountId;

    @Column(name = "changed_fields", columnDefinition = "text")
    private String changedFields;

    @Column(name = "previous_role")
    private UserRole previousRole;

    @Column(name = "requested_role")
    private UserRole requestedRole;

    @Column(length = 32)
    private String source;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private AuditOutcome outcome;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected AuditEvent() {
    }

    public AuditEvent(String id, String actorId, String action) {
        this(id, actorId, action, null, null);
    }

    public AuditEvent(String id, String actorId, String action, String targetAccountId, String changedFields) {
        this.id = id;
        this.actorId = actorId;
        this.action = action;
        this.targetAccountId = targetAccountId;
        this.changedFields = changedFields;
    }

    public static AuditEvent roleChange(String id, String actorId, String targetId, UserRole previousRole,
                                       UserRole requestedRole, AuditOutcome outcome) {
        var event = new AuditEvent(id, actorId, "user.role_change", targetId,
                outcome == AuditOutcome.SUCCESS ? "role" : null);
        event.previousRole = previousRole;
        event.requestedRole = requestedRole;
        event.source = "PORTAL_API";
        event.outcome = outcome;
        return event;
    }

    @PrePersist
    void assignCreatedAt() {
        if (createdAt == null) createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
}
