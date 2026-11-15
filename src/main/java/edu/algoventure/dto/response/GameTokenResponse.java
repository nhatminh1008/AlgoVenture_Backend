package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class GameTokenResponse {
    String userId;
    String email;
    String fullName;
    String role;
    String token;
    String tokenType;
    long expiresIn;
    long expiresAt;
}
