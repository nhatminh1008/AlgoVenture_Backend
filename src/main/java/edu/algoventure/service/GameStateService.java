package edu.algoventure.service;

import edu.algoventure.dto.response.GameStateResponse;

public interface GameStateService {
    GameStateResponse state(String userId);
}
