package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

import lombok.Value;

@Value
public class GameStateResponse {
    GameProfileResponse profile;
    Map<String, Boolean> completed;
    Map<String, List<Integer>> linkedLevels;
    List<LessonProgressResponse> lessonProgress;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<LessonRuleResponse> lessonRules;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Boolean leaderboardEnabled;
    List<String> bubbleDifficulties;
    BubbleNextActionResponse bubbleNextAction;
    Boolean selectionStarted;
}
