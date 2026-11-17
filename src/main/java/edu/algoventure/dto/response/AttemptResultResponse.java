package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record AttemptResultResponse(String clientAttemptId, String lessonId, String status,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) LessonAttemptScore attemptScore,
                                    List<PlayerAchievement> newAchievements) {
}
