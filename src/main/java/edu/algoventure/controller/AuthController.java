package edu.algoventure.controller;

import io.swagger.v3.oas.annotations.Parameter;

import edu.algoventure.dto.response.CsrfTokenResponse;
import edu.algoventure.dto.response.HealthResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        return ResponseEntity.ok(authService.health());
    }

    @GetMapping("/auth/csrf")
    public ResponseEntity<CsrfTokenResponse> getCsrfToken(
            @Parameter(hidden = true) CsrfToken csrfToken) {
        return ResponseEntity.ok(authService.csrf(csrfToken));
    }

    @PostMapping("/auth/login")
    public ResponseEntity<AccountResponse> login(@Valid @RequestBody LoginRequest loginRequest,
                                                 HttpServletRequest request,
                                                 HttpServletResponse response) {
        return ResponseEntity.ok(authService.login(loginRequest, request, response));
    }

    @GetMapping("/profile")
    public ResponseEntity<AccountResponse> getProfile(Authentication authentication) {
        return ResponseEntity.ok(authService.profile(authentication));
    }

    @PutMapping("/profile")
    public ResponseEntity<AccountResponse> updateProfile(Authentication authentication,
            @Valid @RequestBody UpdatePersonalProfileRequest profile) {
        return ResponseEntity.ok(authService.updateProfile(authentication, profile));
    }

    @GetMapping("/auth/me")
    public ResponseEntity<AccountResponse> getCurrentUser(Authentication authentication) {
        return ResponseEntity.ok(authService.me(authentication));
    }
}
