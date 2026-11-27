package edu.algoventure.model;

import edu.algoventure.enums.AssignmentStatus;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.Getter;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "assignments")
@Getter
public class Assignment {
    @Id @Column(length = 36)
    private String id;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_template_id", nullable = false)
    private AssignmentTemplate assignmentTemplate;
    @Column(name = "delivery_request_id")
    private UUID deliveryRequestId;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, length = 20)
    private AssignmentStatus status;
    private LocalDate due;
    @Column(name = "due_time")
    private LocalTime dueTime;
    @Column(name = "max_attempts")
    private Integer maxAttempts;
    @Column(name = "allow_retake")
    private Boolean allowRetake;
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;
    @ElementCollection
    @CollectionTable(name = "assignment_recipients", joinColumns = @JoinColumn(name = "assignment_id"))
    @Column(name = "user_id", length = 36, nullable = false)
    @BatchSize(size = 50)
    private Set<String> recipientUserIds = new HashSet<>();

    protected Assignment() {
    }

    public Assignment(String id, String classId, AssignmentTemplate assignmentTemplate, AssignmentStatus status,
        LocalDate due, Collection<String> recipientUserIds, UUID deliveryRequestId) {
        this.id = id;
        this.classId = classId;
        this.assignmentTemplate = assignmentTemplate;
        this.deliveryRequestId = deliveryRequestId;
        updateDraft(status, due, recipientUserIds);
    }

    public void updateDraft(AssignmentStatus status, LocalDate due, Collection<String> recipientUserIds) {
        this.title = assignmentTemplate.getTitle();
        this.description = assignmentTemplate.getDescription();
        this.status = status;
        this.due = due;
        this.recipientUserIds.clear();
        this.recipientUserIds.addAll(recipientUserIds);
    }

    public String getTitle() {
        return assignmentTemplate.getTitle();
    }

    public String getDescription() {
        return assignmentTemplate.getDescription();
    }

    public String getLessonIds() {
        return assignmentTemplate.getLessonIds();
    }

    public String getLessonConfigs() {
        return assignmentTemplate.getLessonConfigs();
    }

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }

    public void configureAttempts(LocalTime dueTime, Integer maxAttempts, Boolean allowRetake) {
        this.dueTime = dueTime;
        this.maxAttempts = maxAttempts;
        this.allowRetake = allowRetake;
    }

    public void close() {
        status = AssignmentStatus.CLOSED;
    }
}
