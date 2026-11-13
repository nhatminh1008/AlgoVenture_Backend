package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "lesson_completion_receipts")
@IdClass(LearningAttemptId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class LessonCompletionReceipt {
  @Id
  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Id
  @Column(name = "client_attempt_id", nullable = false, length = 36)
  private String clientAttemptId;

  @Column(name = "lesson_id", nullable = false, length = 50)
  private String lessonId;

  @Column(nullable = false)
  private int stage;

  @Column(name = "assignment_id", length = 36)
  private String assignmentId;
}
