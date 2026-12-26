package edu.algoventure.service;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.LessonAttemptScore;

public interface LessonCompletionService {
    Result complete(String userId, CompleteLessonRequest request);

    Submission completeForPlayer(String email, CompleteLessonRequest request);

    record Submission(String userId, Result result) {}
    record Result(LessonAttemptScore score, boolean checkAchievements) {}
}
