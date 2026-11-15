package edu.algoventure.model;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "assignment_lessons")
@IdClass(AssignmentLessonId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AssignmentLesson {
    @Id
    @Column(name = "assignment_id", nullable = false, length = 36)
    private String assignmentId;
    @Id
    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;
    @Column(name = "sort_order", nullable = false)
    private short sortOrder;
    @Column(name = "config_json", nullable = false, columnDefinition = "text")
    private String configJson;
    @Column(nullable = false)
    private boolean configured;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_id", insertable = false, updatable = false)
    private Assignment assignment;

    public AssignmentLesson(Assignment assignment, String lessonId, int order, String config, boolean configured) {
        this.assignment = assignment;
        this.assignmentId = assignment.getId();
        this.lessonId = lessonId;
        update(order, config, configured);
    }

    public void update(int order, String config, boolean configured) {
        if (order < 1 || order > Short.MAX_VALUE) throw new IllegalArgumentException("Invalid lesson order");
        this.sortOrder = (short) order;
        this.configJson = config;
        this.configured = configured;
    }
}
