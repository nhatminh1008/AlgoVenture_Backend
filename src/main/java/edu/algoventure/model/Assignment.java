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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "assignments")
@Getter
public class Assignment {
    @Id @Column(length = 36)
    private String id;
    @org.hibernate.annotations.Formula("(select cw.parent_id from classroom_work cw where cw.assignment_id=id)")
    private String parentId;
    @org.hibernate.annotations.Formula("(select cw.stage_scope from classroom_work cw where cw.assignment_id=id)")
    private String stageScope;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_template_id", nullable = false)
    private AssignmentTemplate assignmentTemplate;
    @Column(name = "delivery_request_id")
    private UUID deliveryRequestId;
    @Column(name = "original_delivery", updatable = false)
    private String originalDelivery;

    public void rememberDelivery(String value) {
        if(originalDelivery!=null) throw new IllegalStateException("Delivery is already recorded");
        originalDelivery=value;
    }
    @Column(name = "delivered_lesson_configs")
    private String deliveredLessonConfigs;
    @Column(nullable = false, length = 100)
    private String title;
    @Column(nullable = false, length = 1000)
    private String description;
    @Column(nullable = false, length = 20)
    private AssignmentStatus status;
    private LocalDate due;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "due_time")
    private LocalTime dueTime;
    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 1;
    @Column(name = "allow_retake", nullable = false)
    private boolean allowRetake = true;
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
        return deliveredLessonConfigs == null ? assignmentTemplate.getLessonConfigs() : deliveredLessonConfigs;
    }

    public void snapshotLessonConfigs(String configs) {
        deliveredLessonConfigs = configs;
    }

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }

    public void configureDeadline(LocalTime dueTime) {
        this.dueTime = dueTime;
    }

    public void close() {
        status = AssignmentStatus.CLOSED;
    }
}
