package edu.algoventure.model;

import edu.algoventure.enums.QuizStatus;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import lombok.Getter;

@Entity
@Table(name = "quizzes")
@Getter
public class Quiz {
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, length = 20)
    private QuizStatus status;
    @Column
    private LocalDate due;
    @Column(name = "due_time")
    private LocalTime dueTime;
    @Column(name = "max_attempts")
    private Integer maxAttempts;
    @Column(name = "allow_retake")
    private Boolean allowRetake;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String questions;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }

    protected Quiz() {
    }

    public Quiz(String id, String classId, String title, String description, QuizStatus status, LocalDate due, String questions) {
        this.id = id;
        this.classId = classId;
        this.title = title;
        this.description = description;
        this.status = status;
        this.due = due;
        this.questions = questions;
    }

    public void configureAttempts(LocalTime dueTime, Integer maxAttempts, Boolean allowRetake) {
        this.dueTime = dueTime;
        this.maxAttempts = maxAttempts;
        this.allowRetake = allowRetake;
    }

    public void close() {
        status = QuizStatus.CLOSED;
    }

    public void update(String title, String description, QuizStatus status, LocalDate due, String questions) {
        this.title = title;
        this.description = description;
        this.status = status;
        this.due = due;
        this.questions = questions;
    }

    @PrePersist
    void insertTimes() {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    void updateTime() {
        updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
}
