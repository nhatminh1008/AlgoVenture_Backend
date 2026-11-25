package edu.algoventure.service;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.LessonAttemptScore;

public interface LessonCompletionService {
    Result complete(String userId, CompleteLessonRequest request);

    record Result(LessonAttemptScore score, boolean checkAchievements) {}
}
