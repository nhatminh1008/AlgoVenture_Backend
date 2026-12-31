package edu.algoventure.model;

import edu.algoventure.enums.QuizStatus;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import lombok.Getter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "quizzes")
@Getter
public class Quiz {
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @org.hibernate.annotations.Formula("(select cw.parent_id from classroom_work cw where cw.quiz_id=id)")
    private String parentId;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @Column(name = "quiz_template_id", length = 36)
    private String quizTemplateId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, length = 20)
    private QuizStatus status;
    @Column
    private LocalDate due;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "due_time")
    private LocalTime dueTime;
    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 1;
    @Column(name = "allow_retake", nullable = false)
    private boolean allowRetake;
    @Column(name = "duration_minutes")
    private Integer durationMinutes;
    @Column(name = "answers_published", nullable = false)
    private boolean answersPublished;
    @Column(name = "ever_published", nullable = false)
    private boolean everPublished;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String questions;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;
    @Column(name = "recipient_scoped", nullable = false)
    private boolean recipientScoped;
    @Column(name = "publish_request_id")
    private UUID publishRequestId;
    @Column(name = "publication_recipients", columnDefinition = "TEXT")
    private String publicationRecipients;
    @Column(name="original_due")
    private LocalDate originalDue;
    @Column(name="original_due_time")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LOCAL_TIME)
    private LocalTime originalDueTime;
    @ElementCollection
    @CollectionTable(name = "quiz_recipients", joinColumns = @JoinColumn(name = "quiz_id"))
    @Column(name = "user_id", nullable = false, length = 36)
    // Keep the questions and publication snapshot out of per-recipient rows.
    @BatchSize(size = 50)
    private Set<String> recipientUserIds = new HashSet<>();

    public boolean includesRecipient(String userId) {
        return !recipientScoped || recipientUserIds.contains(userId);
    }

    public void setPublicationRecipients(Collection<String> recipients, UUID requestId, String originalRecipients) {
        recipientScoped = true;
        recipientUserIds.addAll(recipients);
        publishRequestId = requestId;
        publicationRecipients = originalRecipients;
        originalDue = due;
        originalDueTime = dueTime;
    }

    public boolean addRecipients(Collection<String> recipients) {
        return recipientUserIds.addAll(recipients);
    }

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

    public void configureDeadline(LocalTime dueTime) {
        this.dueTime = dueTime;
    }

    public void configureDuration(Integer minutes) {
        this.durationMinutes = minutes;
    }

    public void setAnswersPublished(boolean published) {
        answersPublished = published;
        everPublished |= published;
    }

    public void linkTemplate(String templateId) {
        quizTemplateId = templateId;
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
