package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.AlgorithmDifficulty;
import edu.algoventure.enums.AlgorithmStatus;
import lombok.Value;

import java.util.List;

@Value
public class AlgorithmResponse {
    String id;
    String topicId;
    String name;
    AlgorithmDifficulty difficulty;
    AlgorithmStatus status;
    LessonConfiguration config;
    List<String> requiredPrerequisites;
    boolean hasDifficultyPresets;
    boolean hasDifficultyTimeLimits;
    public boolean isHasMapStageTimeLimits() { return LessonConfiguration.hasCourseStageTimeLimits(id); }
    boolean hasScoreThresholds;
    boolean hasHints;
    int openAssignmentCount;
    public boolean isHasSortOrder() { return edu.algoventure.domain.game.SortOrder.supports(id); }
    boolean hasOfficialResult;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    InsertionScoringVersion scoring;
    java.time.Instant maintenanceEstimatedEndAt;
    int sceneVersion;
    int minimumSceneVersion;
}
