package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "lesson_completions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LessonCompletion {
  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Column(name = "lesson_id", nullable = false, length = 50)
  private String lessonId;

  @Column(name = "stage", nullable = false)
  private int stage;

  @Column(name = "completed_at", nullable = false)
  private Instant completedAt;

  public LessonCompletion(String id, String userId, String lessonId, int stage, Instant completedAt) {
    this.id = id;
    this.userId = userId;
    this.lessonId = lessonId;
    this.stage = stage;
    this.completedAt = completedAt;
  }
}
