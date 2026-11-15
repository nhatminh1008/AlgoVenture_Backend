package edu.algoventure.controller;

import edu.algoventure.dto.response.GameTokenResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.ChangePasswordRequest;
import edu.algoventure.dto.request.RegisterLearnerRequest;

import edu.algoventure.service.GameAuthService;
import edu.algoventure.service.PasswordChangeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/auth")
@RequiredArgsConstructor
public class GameAuthController {

    private final GameAuthService gameAuthService;
    private final PasswordChangeService passwordChange;

    @PostMapping("/register")
    public ResponseEntity<GameTokenResponse> register(@Valid @RequestBody RegisterLearnerRequest registerRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(gameAuthService.register(registerRequest));
    }

    @PostMapping("/login")
    public ResponseEntity<GameTokenResponse> login(@Valid @RequestBody LoginRequest loginRequest) {
        return ResponseEntity.ok(gameAuthService.login(loginRequest));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader("Authorization") String authorization) {
        gameAuthService.logout(authorization);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(Authentication authentication,
                                               @Valid @RequestBody ChangePasswordRequest body) {
        passwordChange.change(authentication, body);
        return ResponseEntity.noContent().build();
    }
}
