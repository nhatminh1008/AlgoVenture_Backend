package edu.algoventure.model;

import edu.algoventure.enums.ClassroomLevel;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import lombok.Getter;

/** Hibernate mapping for the existing classrooms table. */
@Entity
@Table(name = "classrooms")
@Getter
public class Classroom {
  @Id @Column(nullable = false, length = 36) private String id;
  @Column(name = "instructor_id", nullable = false, length = 36) private String instructorId;
  @Column(nullable = false, length = 100) private String name;
  @Column(name = "name_key", nullable = false, length = 100) private String nameKey;
  @Column(nullable = false, length = 500) private String description;
  @Column(name = "topic_id", nullable = false, length = 40) private String topicId;
  @Column(nullable = false, length = 20) private ClassroomLevel level;
  @Column(name = "invite_code", nullable = false, length = 8) private String inviteCode;
  @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt;

  @Column(name = "archived_at")
  private java.time.OffsetDateTime archivedAt;

  public void archive(java.time.OffsetDateTime at) {
    archivedAt = at;
  }

  protected Classroom() {}
  public Classroom(String id, String instructorId, String name, String nameKey, String description,
      String topicId, ClassroomLevel level, String inviteCode) {
    this.id = id;
    this.instructorId = instructorId;
    this.name = name;
    this.nameKey = nameKey;
    this.description = description;
    this.topicId = topicId;
    this.level = level;
    this.inviteCode = inviteCode;
  }
  public void update(String name, String nameKey, String description, String topicId, ClassroomLevel level) {
    this.name = name;
    this.nameKey = nameKey;
    this.description = description;
    this.topicId = topicId;
    this.level = level;
  }
  public String getId() { return id; }
  public String getInviteCode() { return inviteCode; }
  public void assignInstructor(String value) { instructorId = value; }
  @PrePersist void assignCreatedAt() { if (createdAt == null) createdAt = OffsetDateTime.now(java.time.ZoneOffset.UTC); }
}
