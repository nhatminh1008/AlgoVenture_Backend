package edu.algoventure.controller;

import edu.algoventure.dto.response.GameTokenResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.ChangePasswordRequest;
import edu.algoventure.dto.request.RegisterLearnerRequest;

import edu.algoventure.service.GameAuthService;
import edu.algoventure.service.PasswordChangeService;
import edu.algoventure.service.AccountService;
import edu.algoventure.security.UsernamePolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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
    private final AccountService accounts;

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
        // Unity discards its bearer token on logout.
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(Authentication authentication,
                                               @Valid @RequestBody ChangePasswordRequest body) {
        passwordChange.change(authentication, body);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/username")
    public Username currentUsername(Authentication authentication) {
        return new Username(accounts.byEmail(authentication.getName()).getUsername());
    }

    @PutMapping("/username")
    public Username changeUsername(Authentication authentication, @Valid @RequestBody UsernameChange body) {
        var account = accounts.byEmail(authentication.getName());
        return new Username(accounts.changeUsername(account.id(), body.username()).getUsername());
    }

    public record Username(String username) {}
    public record UsernameChange(@NotBlank @Pattern(regexp = UsernamePolicy.PATTERN, message = UsernamePolicy.MESSAGE) String username) {}
}
