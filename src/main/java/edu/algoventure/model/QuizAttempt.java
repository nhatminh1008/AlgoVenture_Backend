package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

import lombok.Getter;

@Entity
@Table(name = "quiz_attempts")
@Getter
public class QuizAttempt {
    @Id
    @Column(length = 36)
    private String id;
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;
    @Column(name = "quiz_id", nullable = false, length = 36)
    private String quizId;
    @Column(name = "client_id", nullable = false, length = 36)
    private String clientId;
    @Column(name = "submitted_at", nullable = false)
    private OffsetDateTime submittedAt;
    @Column(nullable = false, columnDefinition = "text")
    private String result;
    @Column(nullable = false)
    private int score;

    protected QuizAttempt() {
    }

    public QuizAttempt(String id, String userId, String quizId, String clientId,
                       OffsetDateTime submittedAt, String result, int score) {
        this.id = id;
        this.userId = userId;
        this.quizId = quizId;
        this.clientId = clientId;
        this.submittedAt = submittedAt;
        this.result = result;
        this.score = score;
    }
}
