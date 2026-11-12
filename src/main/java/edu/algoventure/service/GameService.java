package edu.algoventure.service;

import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;

import org.springframework.security.core.Authentication;

public interface GameService {
    String user(Authentication auth);
    GameStateResponse state(Authentication auth);
    GameStateResponse profile(Authentication auth, UpdateGameProfileRequest v);
    BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId);
    GameStateResponse complete(Authentication auth, CompleteLessonRequest v);
    CurriculumResponse curriculum();
    LeaderboardResponse leaderboard(Authentication auth, String period);
}
