package edu.algoventure.model;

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
@Table(name = "lesson_progress")
@IdClass(LessonProgressId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LessonProgress {
    @Id
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Id
    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;

    @Column(name = "highest_stage", nullable = false)
    private int highestStage;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "first_completed_at", nullable = true)
    private Instant firstCompletedAt;

    @Column(name = "last_completed_at", nullable = true)
    private Instant lastCompletedAt;

    public LessonProgress(String userId, String lessonId, int highestStage, String status, Instant firstCompletedAt, Instant lastCompletedAt) {
        this.userId = userId;
        this.lessonId = lessonId;
        this.highestStage = highestStage;
        this.status = status;
        this.firstCompletedAt = firstCompletedAt;
        this.lastCompletedAt = lastCompletedAt;
    }
}
