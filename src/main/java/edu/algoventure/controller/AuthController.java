package edu.algoventure.controller;

import edu.algoventure.model.Account;
import edu.algoventure.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AuthDtos.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @GetMapping("/health")
    public ResponseEntity<?> health() {
        return ResponseEntity.ok(authService.health());
    }

    @GetMapping("/auth/csrf")
    public ResponseEntity<?> getCsrfToken(
            @io.swagger.v3.oas.annotations.Parameter(hidden = true) CsrfToken csrfToken) {
        return ResponseEntity.ok(authService.csrf(csrfToken));
    }

    @PostMapping("/auth/login")
    public ResponseEntity<Account> login(@Valid @RequestBody Login loginRequest,
                                         HttpServletRequest request,
                                         HttpServletResponse response) {
        return ResponseEntity.ok(authService.login(loginRequest, request, response));
    }

    @GetMapping("/auth/me")
    public ResponseEntity<Account> getCurrentUser(Authentication authentication) {
        return ResponseEntity.ok(authService.me(authentication));
    }
}
