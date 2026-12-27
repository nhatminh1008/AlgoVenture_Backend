package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.Value;
import lombok.With;

@Value
public class GameStateResponse {
    GameProfileResponse profile;
    Map<String, Boolean> completed;
    Map<String, List<Integer>> linkedLevels;
    List<LessonProgressResponse> lessonProgress;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<LessonRuleResponse> lessonRules;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Boolean leaderboardEnabled;
    List<String> bubbleDifficulties;
    BubbleNextActionResponse bubbleNextAction;
    Boolean selectionStarted;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    UUID guestBubbleTrialId;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    LessonAttemptScore attemptScore;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<PlayerAchievement> achievements;
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<PlayerAchievement> newAchievements;
    Map<String, List<String>> mixedDifficulties;
    Map<String, Integer> mapCourseStages;
    List<String> mapEasyPassedLessonIds;
    Map<String, List<String>> mapPassedDifficulties;
    Map<String, Map<Integer, Integer>> mapBestStars;
    List<String> unlockedLessonIds;
    List<String> unlockedTopicIds;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String newlyUnlockedLessonId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String newlyUnlockedTopicId;
}
