package edu.algoventure.domain.game.bubble;

import edu.algoventure.enums.PracticeSource;

import edu.algoventure.enums.GameDifficulty;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.dto.request.UploadBubbleAttemptRequest;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class BubbleAttemptMetadata {
    private int schemaVersion;
    private String engineVersion;
    private String lessonId;
    private String mode;
    private PracticeSource source;
    private UUID assignmentId;
    private GameDifficulty difficulty;
    private List<Integer> input;
    private Instant startedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String activity;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String exerciseId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID recommendationId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer timeLimitSeconds;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String sortOrder;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean guestImported;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer timingRulesVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID difficultyRecommendationId;

    public BubbleAttemptMetadata(UploadBubbleAttemptRequest v) {
        this(v.getSchemaVersion(), v.getEngineVersion(), v.getLessonId(), v.getMode(), v.getSource(), v.getAssignmentId(),
                v.getDifficulty(), v.getInput(), v.getStartedAt(), v.getActivity(), v.getExerciseId(), v.getRecommendationId(),
                v.getTimeLimitSeconds(), v.getSortOrder(), v.getGuestTrialId() == null ? null : true, v.getTimingRulesVersion(),
                v.getDifficultyRecommendationId());
    }
}
