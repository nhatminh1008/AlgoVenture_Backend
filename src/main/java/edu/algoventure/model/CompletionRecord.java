package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * One awarded map stage or one assignment outcome; imported progress alone is not an award.
 */
@Entity
@Table(name = "completion_records")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CompletionRecord {
    @Id
    @Column(length = 36)
    private String id;
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;
    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;
    @Column(nullable = false)
    private int stage;
    @Column(name = "assignment_id", length = 36)
    private String assignmentId;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "award_recorded", nullable = false)
    private boolean awardRecorded;
    @Column(name = "progress_recorded", nullable = false)
    private boolean progressRecorded;
    @Column(name = "progress_status", length = 20)
    private String progressStatus;
    @Column(name = "progress_completed_at")
    private Instant progressCompletedAt;

    public CompletionRecord(String id, String userId, String lessonId, int stage, Instant completedAt) {
        this.id = id;
        this.userId = userId;
        this.lessonId = lessonId;
        this.stage = stage;
        this.completedAt = completedAt;
        this.awardRecorded = true;
    }

    public static CompletionRecord assignment(String id, String assignmentId, String userId, String lessonId, Instant completedAt) {
        var row = new CompletionRecord();
        row.id = id;
        row.assignmentId = assignmentId;
        row.userId = userId;
        row.lessonId = lessonId;
        row.stage = 1;
        row.recordAssignmentAward(completedAt);
        return row;
    }

    public void recordAssignmentAward(Instant when) {
        if (assignmentId == null) throw new IllegalStateException("Assignment scope is required");
        if (!awardRecorded) {
            completedAt = when;
            awardRecorded = true;
        }
        // Retain a migrated progress timestamp; it describes a different original source record.
        if (!progressRecorded) {
            progressRecorded = true;
            progressStatus = "completed";
            progressCompletedAt = when;
        }
    }
}
