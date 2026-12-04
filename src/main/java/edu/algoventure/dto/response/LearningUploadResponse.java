package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.enums.AttemptStatus;

import java.util.UUID;
import java.util.List;
import java.util.Map;

import lombok.Value;

@Value
public class LearningUploadResponse {
    UUID clientAttemptId;
    int acknowledgedSequence;
    AttemptStatus status;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer clientTimeScore;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> mapEasyPassedLessonIds;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Map<String, List<String>> mapPassedDifficulties;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Map<String, Map<Integer, Integer>> mapBestStars;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> unlockedLessonIds;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> unlockedTopicIds;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String newlyUnlockedLessonId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String newlyUnlockedTopicId;
}
