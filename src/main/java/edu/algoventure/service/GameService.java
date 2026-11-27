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

import org.springframework.security.core.Authentication;

public interface GameService {
    String user(Authentication auth);

    GameStateResponse state(Authentication auth);

    List<LessonRuleResponse> lessonRules();

    void requireAssignmentLessonAccess(Authentication auth, String assignmentId, String lessonId, Integer stage, boolean starting);

    GameStateResponse profile(Authentication auth, UpdateGameProfileRequest v);

    default BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String difficulty) {
        return issueBubbleChallenge(auth, assignmentId, difficulty, false);
    }
    BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String difficulty, boolean adaptiveWarmup);

    GameStateResponse complete(Authentication auth, CompleteLessonRequest v);

    AttemptResultResponse attemptResult(Authentication auth, String attemptId);

    CurriculumResponse curriculum();

    LeaderboardResponse leaderboard(Authentication auth, String period);
}
