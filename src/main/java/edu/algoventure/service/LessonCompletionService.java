package edu.algoventure.service;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.LessonAttemptScore;

public interface LessonCompletionService {
    Result complete(String userId, CompleteLessonRequest request);

    Submission completeForPlayer(String email, CompleteLessonRequest request);

    /** The upload already holds the player lock and contains the complete Bubble Sort proof. */
    void completeVerifiedBubble(String userId, String workId, java.util.UUID attemptId, java.time.Instant receivedAt);

    record Submission(String userId, Result result) {}
    record Result(LessonAttemptScore score, boolean checkAchievements) {}
}
