package edu.algoventure.service;

import edu.algoventure.domain.game.LessonCompletionSnapshot.LinkedProgress;

import java.time.Instant;

public interface GameProgressService {
    void recordAcceptedAttempt(String userId, String lessonId, int stage, boolean lessonCompleted, Instant completedAt);

    void recordAcceptedLinkedAttempt(String userId, String lessonId, LinkedProgress progress, Instant activityAt);

    void recordAcceptedAssignmentAttempt(String userId);
}
