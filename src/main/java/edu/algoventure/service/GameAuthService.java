package edu.algoventure.service;

import edu.algoventure.dto.response.GameTokenResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.RegisterLearnerRequest;


public interface GameAuthService {
    GameTokenResponse register(RegisterLearnerRequest request);

    GameTokenResponse login(LoginRequest request);

    void logout(String authorization);
}
