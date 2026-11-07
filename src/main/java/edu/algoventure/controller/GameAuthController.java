package edu.algoventure.controller;

import edu.algoventure.service.GameAuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameAuthDtos.*;

@RestController
@RequestMapping("/api/game/auth")
@RequiredArgsConstructor
public class GameAuthController {

    private final GameAuthService gameAuthService;

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody Register registerRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(gameAuthService.register(registerRequest));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody Login loginRequest) {
        return ResponseEntity.ok(gameAuthService.login(loginRequest));
    }

    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(Authentication authentication) {
        return ResponseEntity.ok(gameAuthService.me(authentication));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader("Authorization") String authorization) {
        gameAuthService.logout(authorization);
        return ResponseEntity.noContent().build();
    }
}
