package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "game_challenges")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameChallenge {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.SMALLINT)
    @Column(name = "classroom_stage")
    private Integer classroomStage;

    @Column(name = "scene_version", nullable = false, updatable = false)
    private int sceneVersion = 1;

    public void assignScene(int version) {
        if (version < 1) throw new IllegalArgumentException("Invalid scene version");
        sceneVersion = version;
    }

    public void assignStage(int stage) {
        if (assignmentId == null || stage<1 || stage>3) throw new IllegalArgumentException("Invalid classroom stage");
        classroomStage=stage;
    }

    @Column(name = "assignment_id", length = 36)
    private String assignmentId;

    @Column(nullable = false, length = 10)
    private String difficulty;

    @Column(name = "input_json", nullable = false, columnDefinition = "text")
    private String inputJson;

    @Column(name = "time_limit_seconds")
    private Integer timeLimitSeconds;

    @Column(name = "map_exercise_id", length = 100)
    private String mapExerciseId;

    @Column(name = "result_config", insertable = false, updatable = false, columnDefinition = "text")
    @Generated
    private String resultConfig;

    @Column(name = "issued_at", insertable = false, updatable = false)
    @Generated
    private Instant issuedAt;

    public GameChallenge(String id, String userId, String lessonId, String assignmentId, String difficulty, String inputJson,
                         Integer timeLimitSeconds) {
        this(id, userId, lessonId, assignmentId, difficulty, inputJson, timeLimitSeconds, null);
    }

    public GameChallenge(String id, String userId, String lessonId, String assignmentId, String difficulty, String inputJson,
                         Integer timeLimitSeconds, String mapExerciseId) {
        this.mapExerciseId = mapExerciseId;
        this.id = id;
        this.userId = userId;
        this.lessonId = lessonId;
        this.assignmentId = assignmentId;
        this.difficulty = difficulty;
        this.inputJson = inputJson;
        this.timeLimitSeconds = timeLimitSeconds;
    }

    public boolean acceptsSubmissionAt(Instant submittedAt) {
        return acceptsSubmissionAt(submittedAt, timeLimitSeconds);
    }

    public boolean acceptsSubmissionAt(Instant submittedAt, Integer limitSeconds) {
        return issuedAt != null && limitSeconds != null && !submittedAt.isBefore(issuedAt)
                && submittedAt.isBefore(issuedAt.plusSeconds(limitSeconds));
    }

    public GameChallenge(String id, String userId, String lessonId, String assignmentId, String difficulty, String inputJson) {
        this(id, userId, lessonId, assignmentId, difficulty, inputJson, null);
    }
}
