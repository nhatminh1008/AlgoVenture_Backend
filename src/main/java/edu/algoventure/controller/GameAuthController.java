package edu.algoventure.controller;

import edu.algoventure.dto.response.GameTokenResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.RegisterLearnerRequest;

import edu.algoventure.service.GameAuthService;
import edu.algoventure.service.GameCredentialService;
import edu.algoventure.service.AccountService;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.UsernamePolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/auth")
@RequiredArgsConstructor
public class GameAuthController {
    private static final String OTP = "[0-9]{6}";

    private final GameAuthService gameAuthService;
    private final GameCredentialService credentials;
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

    @PostMapping("/email-change/code-requests")
    public ResponseEntity<GameCredentialService.Challenge> requestCurrentEmailCode(JwtAuthenticationToken auth,
            @Valid @RequestBody EmailAddress body, HttpServletRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(credentials.requestCurrentEmail(auth, body.email(), request.getRemoteAddr()));
    }

    @PostMapping("/email-change/code-verifications")
    public ResponseEntity<Void> verifyCurrentEmailCode(JwtAuthenticationToken auth, @Valid @RequestBody CodeProof body) {
        credentials.verifyCurrentEmail(auth, body.challengeId(), body.otp());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/email-change/new-code-requests")
    public ResponseEntity<GameCredentialService.Challenge> requestNewEmailCode(JwtAuthenticationToken auth,
            @Valid @RequestBody NewEmail body, HttpServletRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(credentials.requestNewEmail(auth, body.challengeId(), body.email(), request.getRemoteAddr()));
    }

    @PostMapping("/email-change")
    public ResponseEntity<Void> changeEmail(JwtAuthenticationToken auth, @Valid @RequestBody CodeProof body) {
        credentials.changeEmail(auth, body.challengeId(), body.otp());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/password-change/code-requests")
    public ResponseEntity<GameCredentialService.Challenge> requestPasswordChange(JwtAuthenticationToken auth,
            HttpServletRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(credentials.requestPassword(auth, request.getRemoteAddr()));
    }

    @PostMapping("/password-change/code-verifications")
    public ResponseEntity<GameCredentialService.Grant> verifyPasswordChange(JwtAuthenticationToken auth,
            @Valid @RequestBody CodeProof body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(credentials.verifyPassword(auth, body.challengeId(), body.otp()));
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(JwtAuthenticationToken auth, @Valid @RequestBody OtpPasswordChange body) {
        credentials.changePassword(auth, body.token(), body.newPassword(), body.confirmation());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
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

    public record EmailAddress(@NotBlank @Email @Size(max = 254) String email) {}
    public record NewEmail(@NotNull UUID challengeId, @NotBlank @Email @Size(max = 254) String email) {}
    public record CodeProof(@NotNull UUID challengeId, @NotNull @Pattern(regexp = OTP) String otp) {
        @Override public String toString() { return "Game credential change code"; }
    }
    public record OtpPasswordChange(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
            @NotBlank @Size(max = PasswordPolicy.BCRYPT_MAX_BYTES) String newPassword,
            @NotBlank @Size(max = PasswordPolicy.BCRYPT_MAX_BYTES) String confirmation) {
        @Override public String toString() { return "Game password change"; }
    }
}
