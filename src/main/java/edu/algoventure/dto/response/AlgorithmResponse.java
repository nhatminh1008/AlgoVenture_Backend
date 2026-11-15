package edu.algoventure.dto.response;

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
    boolean hasScoreThresholds;
    boolean hasHints;
}
