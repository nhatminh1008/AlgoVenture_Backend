package edu.algoventure.service;

import edu.algoventure.dto.response.GameStateResponse;

public interface GameStateService {
    default GameStateResponse state(String userId) { return state(userId, null, null); }
    GameStateResponse state(String userId, String completedAttempt, String ratingLessonId);
}
