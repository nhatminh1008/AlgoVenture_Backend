package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "game_challenges")
@Getter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameChallenge {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "lesson_id", nullable = false, length = 50)
    private String lessonId;

    @Column(name = "assignment_id", length = 36)
    private String assignmentId;

    @Column(nullable = false, length = 10)
    private String difficulty;

    @Column(name = "input_json", nullable = false, columnDefinition = "text")
    private String inputJson;

    @Column(name = "time_limit_seconds")
    private Integer timeLimitSeconds;

    public GameChallenge(String id, String userId, String lessonId, String assignmentId, String difficulty, String inputJson) {
        this(id, userId, lessonId, assignmentId, difficulty, inputJson, null);
    }
}
