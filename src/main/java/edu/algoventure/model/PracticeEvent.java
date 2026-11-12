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
@Table(name = "practice_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PracticeEvent {
  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Column(name = "client_id", nullable = false, length = 36)
  private String clientId;

  @Column(name = "lesson_id", nullable = false, length = 50)
  private String lessonId;

  @Column(name = "stage", nullable = false)
  private int stage;

  @Column(name = "completed_at", nullable = false)
  private Instant completedAt;

  public PracticeEvent(String id, String userId, String clientId, String lessonId, int stage, Instant completedAt) {
    this.id = id;
    this.userId = userId;
    this.clientId = clientId;
    this.lessonId = lessonId;
    this.stage = stage;
    this.completedAt = completedAt;
  }
}
