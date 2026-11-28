package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.Getter;

@Entity
@Table(name = "quiz_templates")
@Getter
public class QuizTemplate {
    @Id @Column(length = 36)
    private String id;
    @Column(name = "instructor_id", nullable = false, length = 36)
    private String instructorId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String questions;
    private OffsetDateTime lockedAt;
    private OffsetDateTime archivedAt;

    protected QuizTemplate() {}

    public QuizTemplate(String id, String instructorId, String title, String description, String questions) {
        this.id = id;
        this.instructorId = instructorId;
        update(title, description, questions);
    }

    public void update(String title, String description, String questions) {
        this.title = title;
        this.description = description;
        this.questions = questions;
    }

    public void lock(OffsetDateTime at) {
        if (lockedAt == null) lockedAt = at;
    }

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }
}
