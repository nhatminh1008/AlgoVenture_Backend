package edu.algoventure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

/** Internal audit trail mapping; never serialized as an API response directly. */
@Entity
@Table(name = "audit_events")
public class AuditEventEntity {
  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "actor_id", length = 36)
  private String actorId;

  @Column(name = "action", nullable = false, length = 100)
  private String action;

  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt;

  protected AuditEventEntity() {}

  public AuditEventEntity(String id, String actorId, String action) {
    this.id = id;
    this.actorId = actorId;
    this.action = action;
  }

  @PrePersist
  void assignCreatedAt() {
    if (createdAt == null) createdAt = OffsetDateTime.now(java.time.ZoneOffset.UTC);
  }
}
