package edu.algoventure.service;

import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.AttemptResultResponse;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;

import edu.algoventure.dto.response.LessonRuleResponse;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.Authentication;

public interface GameService {
    String user(Authentication auth);

    GameStateResponse state(Authentication auth);

    List<LessonRuleResponse> lessonRules();

    record AssignmentTiming(java.time.Instant dueAt, java.time.Instant serverTime,
                            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                            Long elapsedSinceIssueMs,
                            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                            Long rawElapsedSinceIssueMs) {}
    AssignmentTiming requireAssignmentLessonAccess(Authentication auth, String assignmentId, String lessonId,
                                                 Integer stage, boolean starting, boolean timing, UUID clientAttemptId);

    GameStateResponse profile(Authentication auth, UpdateGameProfileRequest v);

    default BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String difficulty) {
        return issueBubbleChallenge(auth, assignmentId, difficulty, false);
    }
    default BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String difficulty, boolean adaptiveWarmup) {
        return issueBubbleChallenge(auth, assignmentId, difficulty, adaptiveWarmup, null);
    }
    BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String difficulty, boolean adaptiveWarmup,
                                                UUID clientRequestId);

    GameStateResponse complete(Authentication auth, CompleteLessonRequest v);

    AttemptResultResponse attemptResult(Authentication auth, String attemptId);

    CurriculumResponse curriculum();

    LeaderboardResponse leaderboard(Authentication auth, String period);
}
