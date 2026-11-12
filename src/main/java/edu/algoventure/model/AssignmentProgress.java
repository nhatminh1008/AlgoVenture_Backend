package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

import lombok.Getter;

@Entity
@IdClass(AssignmentProgressId.class)
@Table(name = "assignment_progress")
@Getter
public class AssignmentProgress {
    @Id
    @Column(name = "assignment_id", length = 36)
    private String assignmentId;
    @Id
    @Column(name = "user_id", length = 36)
    private String userId;
    @Id
    @Column(name = "lesson_id", length = 50)
    private String lessonId;
    @Column(nullable = false, length = 20)
    private String status;
    @Column(name = "completed_at", nullable = false)
    private OffsetDateTime completedAt;

    protected AssignmentProgress() {
    }

  public AssignmentProgress(AssignmentProgressId id, OffsetDateTime completedAt) {
    this.assignmentId = id.getAssignmentId();
    this.userId = id.getUserId();
    this.lessonId = id.getLessonId();
    this.status = "completed";
    this.completedAt = completedAt;
  }
}
