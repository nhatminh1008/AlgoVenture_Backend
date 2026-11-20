package edu.algoventure.model;

import edu.algoventure.enums.AttemptStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "learning_attempts")
@IdClass(LearningAttemptId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearningAttempt {
    @Id
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Id
    @Column(name = "client_attempt_id", nullable = false, length = 36)
    private String clientAttemptId;

    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;

    @Column(name = "metadata", nullable = false, columnDefinition = "text")
    private String metadata;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "status", nullable = false, length = 20)
    private AttemptStatus status;

    @Column(name = "event_count", nullable = false)
    private int eventCount;

    @Column(name = "client_time_score")
    private Integer clientTimeScore;

    @Column(name = "finalized_legacy_score", columnDefinition = "text")
    private String finalizedLegacyScore;

    public void finalizeLegacyScore(String score) {
        finalizedLegacyScore = score;
    }

    public LearningAttempt(String userId, String clientAttemptId, String lessonId, String metadata, Instant startedAt) {
        this.userId = userId;
        this.clientAttemptId = clientAttemptId;
        this.lessonId = lessonId;
        this.metadata = metadata;
        this.startedAt = startedAt;
        this.receivedAt = Instant.now();
        this.updatedAt = receivedAt;
        this.status = AttemptStatus.IN_PROGRESS;
    }

    public void acknowledge(AttemptStatus status, int eventCount, Integer clientTimeScore) {
        this.status = status;
        this.eventCount = eventCount;
        this.clientTimeScore = clientTimeScore;
        this.updatedAt = Instant.now();
    }
}
