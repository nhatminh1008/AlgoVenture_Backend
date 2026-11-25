package edu.algoventure.model;

import edu.algoventure.dto.response.LessonAttemptScore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Completion idempotency and optional practice history, independent of telemetry attempt IDs.
 */
@Entity
@Table(name = "accepted_attempts")
@IdClass(AcceptedAttemptId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AcceptedAttempt {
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
    @Column(name = "receipt_recorded", nullable = false)
    private boolean receiptRecorded;
    @Column(name = "practice_event_id", length = 36)
    private String practiceEventId;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(nullable = false, length = 30)
    private String provenance;

    private Long configurationVersion;
    private Integer validMoves;
    private Integer verifiedErrors;
    private Integer score;
    private Integer stars;
    private Integer timeScore;

    public AcceptedAttempt(String userId, String clientAttemptId, String lessonId, int stage,
                           String assignmentId, boolean receiptRecorded, String practiceEventId,
                           Instant completedAt, String provenance) {
        this.userId = userId;
        this.clientAttemptId = clientAttemptId;
        this.lessonId = lessonId;
        this.stage = stage;
        this.assignmentId = assignmentId;
        this.receiptRecorded = receiptRecorded;
        this.practiceEventId = practiceEventId;
        this.completedAt = completedAt;
        this.provenance = provenance;
    }

    public static AcceptedAttempt accepted(String userId, String attemptId, String lessonId, int stage,
                                           String assignmentId, String practiceEventId, Instant completedAt,
                                           LessonAttemptScore result) {
        var receipt = new AcceptedAttempt(userId, attemptId, lessonId, stage, assignmentId, true, practiceEventId, completedAt, "receipt");
        if (result != null) {
            if (!attemptId.equals(result.clientAttemptId())) throw new IllegalArgumentException("Score belongs to a different attempt");
            receipt.configurationVersion = result.configurationVersion();
            receipt.validMoves = result.validMoves();
            receipt.verifiedErrors = result.verifiedErrors();
            receipt.score = result.score();
            receipt.stars = result.stars();
            receipt.timeScore = result.timeScore();
        }
        return receipt;
    }

    public LessonAttemptScore attemptScore() {
        return validMoves == null ? null : new LessonAttemptScore(clientAttemptId, configurationVersion,
                validMoves, verifiedErrors, score, stars, timeScore);
    }
}
