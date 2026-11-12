package edu.algoventure.service;

import java.time.Instant;

public interface GameProgressService {
  void recordAcceptedAttempt(String userId, String lessonId, int stage, boolean lessonCompleted, Instant completedAt);
  void recordAcceptedAssignmentAttempt(String userId);
}
