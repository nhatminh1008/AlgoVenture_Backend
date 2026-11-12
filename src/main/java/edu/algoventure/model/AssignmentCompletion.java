package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "assignment_completions")
@IdClass(AssignmentProgressId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AssignmentCompletion {
  @Id
  @Column(name = "assignment_id", nullable = false, length = 36)
  private String assignmentId;

  @Id
  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Id
  @Column(name = "lesson_id", nullable = false, length = 50)
  private String lessonId;

  @Column(name = "completed_at", nullable = false)
  private OffsetDateTime completedAt;

  public AssignmentCompletion(String assignmentId, String userId, String lessonId, OffsetDateTime completedAt) {
    this.assignmentId = assignmentId;
    this.userId = userId;
    this.lessonId = lessonId;
    this.completedAt = completedAt;
  }
}
