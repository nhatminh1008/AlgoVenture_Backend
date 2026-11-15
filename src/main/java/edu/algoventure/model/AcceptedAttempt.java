package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Completion idempotency and optional practice history, independent of telemetry attempt IDs.
 */
@Entity
@Table(name = "accepted_attempts")
@IdClass(AcceptedAttemptId.class)
@Getter
@AllArgsConstructor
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

    public static AcceptedAttempt accepted(String userId, String attemptId, String lessonId, int stage,
                                           String assignmentId, String practiceEventId, Instant completedAt) {
        return new AcceptedAttempt(userId, attemptId, lessonId, stage, assignmentId, true, practiceEventId, completedAt, "receipt");
    }
}
