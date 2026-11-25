package edu.algoventure.controller;

import io.swagger.v3.oas.annotations.Parameter;

import edu.algoventure.dto.response.CsrfTokenResponse;
import edu.algoventure.dto.response.HealthResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.ChangePasswordRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.service.AuthService;
import edu.algoventure.service.PasswordChangeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasswordChangeService passwordChange;
    private final ApplicationAvailability availability;

    // Kiểm tra trạng thái hoạt động của Backend.
    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        boolean ready = availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC;
        return ResponseEntity.status(ready ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .cacheControl(CacheControl.noStore()).body(new HealthResponse(ready ? "UP" : "OUT_OF_SERVICE"));
    }

    // Lấy token CSRF để gửi các yêu cầu thay đổi dữ liệu từ web.
    @GetMapping("/auth/csrf")
    public ResponseEntity<CsrfTokenResponse> getCsrfToken(
            @Parameter(hidden = true) CsrfToken csrfToken) {
        return ResponseEntity.ok(new CsrfTokenResponse(csrfToken.getToken(), csrfToken.getHeaderName()));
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

    // Lấy thông tin tài khoản theo phiên đăng nhập hiện tại.
    @GetMapping("/auth/me")
    public ResponseEntity<AccountResponse> getCurrentUser(Authentication authentication) {
        return ResponseEntity.ok(authService.me(authentication));
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<Void> changePassword(Authentication authentication,
                                               @Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request, HttpServletResponse response) {
        passwordChange.change(authentication, body);
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        return ResponseEntity.noContent().build();
    }
}
