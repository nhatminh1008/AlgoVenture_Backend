package edu.algoventure.controller;

import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.GoogleOpenId;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.security.PortalSession;
import edu.algoventure.service.GoogleAccountService;
import edu.algoventure.service.GoogleOnboardingService;
import edu.algoventure.service.GoogleOnboardingService.Form;
import edu.algoventure.service.GoogleOnboardingService.Grant;
import edu.algoventure.service.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.Serializable;
import java.net.URI;
import java.time.Instant;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class GoogleAuthController {
    private static final String ATTEMPT = GoogleAuthController.class.getName() + ".attempt";
    private static final String ONBOARDING = GoogleAuthController.class.getName() + ".onboarding";
    private static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final CacheControl NO_STORE = CacheControl.noStore();
    private final GoogleOpenId google;
    private final GoogleAccountService accounts;
    private final GoogleOnboardingService onboarding;
    private final JwtTokenService tokens;
    private final AuthRateLimiter rateLimiter;

    // Cho cổng web biết đăng nhập Google có được bật hay không.
    @GetMapping("/api/auth/google")
    public ResponseEntity<PortalAvailability> portalStatus() {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new PortalAvailability(google.portalEnabled()));
    }

    // Tạo URL đăng nhập Google và lưu thông tin để đối chiếu khi Google trả về.
    @PostMapping("/api/auth/google/start")
    public ResponseEntity<Authorization> startPortal(HttpServletRequest request) {
        var attempt = new Attempt(GoogleOpenId.newSecret(), GoogleOpenId.newSecret(), GoogleOpenId.newSecret(),
                Instant.now().plus(LIFETIME));
        String url = google.portalAuthorizationUrl(attempt.state(), attempt.nonce(), attempt.verifier());
        rateLimiter.checkRegistration("google-portal", request.getRemoteAddr(), 60);
        var session = request.getSession();
        session.removeAttribute(ONBOARDING);
        session.setAttribute(ATTEMPT, attempt);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new Authorization(url));
    }

    // Xử lý phản hồi từ Google để đăng nhập hoặc chuyển sang bước bổ sung hồ sơ.
    @GetMapping("/api/auth/google/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String state,
            @RequestParam(required = false) String code, @RequestParam(required = false) String error,
            HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(ATTEMPT) instanceof Attempt attempt)
                || !GoogleOpenId.same(attempt.state(), state)) return backToPortal("failed");

        session.removeAttribute(ATTEMPT);
        if (error != null || code == null || !attempt.expiresAt().isAfter(Instant.now())) return backToPortal("failed");
        try {
            var identity = google.exchangePortal(code, attempt.verifier(), attempt.nonce());
            var account = accounts.signIn(identity, true);
            if (account == null) {
                var grant = onboarding.start(identity, true);
                request.changeSessionId();
                session.setAttribute(ONBOARDING, grant);
                return redirect("/google-onboarding");
            }
            PortalSession.establish(account, request, response);
            return backToPortal(null);
        } catch (ApplicationException ex) {
            return backToPortal("failed");
        }
    }

    // Lấy email và thời hạn bổ sung hồ sơ từ phiên hiện tại.
    @GetMapping("/api/auth/google/onboarding")
    public ResponseEntity<OnboardingEmail> portalOnboarding(HttpServletRequest request) {
        var grant = portalGrant(request);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new OnboardingEmail(grant.email(), grant.expiresAt()));
    }

    // Lưu hồ sơ bổ sung để hoàn tất đăng ký Google trên web.
    @PostMapping("/api/auth/google/onboarding")
    public ResponseEntity<Void> finishPortal(@Valid @RequestBody Form form, HttpServletRequest request) {
        var grant = portalGrant(request);
        rateLimiter.checkRegistration("google-p-form", request.getRemoteAddr(), 60);
        onboarding.complete(grant.onboardingToken(), form, true);
        request.getSession(false).removeAttribute(ONBOARDING);
        return ResponseEntity.noContent().cacheControl(NO_STORE).build();
    }

    // Trả về mã ứng dụng Google dùng để đăng nhập trong game.
    @GetMapping("/api/game/auth/google")
    public ResponseEntity<DesktopAvailability> desktopStatus() {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new DesktopAvailability(google.desktopClientId()));
    }

    // Đổi mã Google lấy token game hoặc thông tin để bổ sung hồ sơ.
    @PostMapping("/api/game/auth/google")
    public ResponseEntity<?> desktopLogin(@Valid @RequestBody DesktopCode code, HttpServletRequest request) {
        rateLimiter.checkRegistration("google-desktop", request.getRemoteAddr(), 60);
        return signInGame(google.exchangeDesktop(code.code(), code.verifier(), code.nonce(), code.redirectUri()));
    }

    @GetMapping("/api/game/auth/google/web")
    public ResponseEntity<GameWebAvailability> gameWebStatus() {
        return ResponseEntity.ok().cacheControl(NO_STORE)
                .body(new GameWebAvailability(google.gameWebClientId(), google.gameWebRedirect()));
    }

    @PostMapping("/api/game/auth/google/web")
    public ResponseEntity<?> gameWebLogin(@Valid @RequestBody GameWebCode code, HttpServletRequest request) {
        rateLimiter.checkRegistration("google-game-web", request.getRemoteAddr(), 60);
        return signInGame(google.exchangeGameWeb(code.code(), code.verifier(), code.nonce()));
    }

    private ResponseEntity<?> signInGame(GoogleOpenId.Identity identity) {
        var account = accounts.signIn(identity, false);
        if (account == null) {
            var grant = onboarding.start(identity, false);
            return ResponseEntity.accepted().cacheControl(NO_STORE)
                    .body(new DesktopGrant(grant.onboardingToken(), grant.email(), grant.expiresAt()));
        }
        return ResponseEntity.ok().cacheControl(NO_STORE).body(tokens.issueToken(account));
    }

    // Hoàn tất hồ sơ Google và cấp token đăng nhập game.
    @PostMapping("/api/game/auth/google/onboarding")
    public ResponseEntity<?> finishDesktop(@Valid @RequestBody DesktopOnboarding form, HttpServletRequest request) {
        rateLimiter.checkRegistration("google-u-form", request.getRemoteAddr(), 60);
        var account = onboarding.complete(form.onboardingToken(), form.profile(), false);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(tokens.issueToken(account));
    }

    // Lấy thông tin bổ sung hồ sơ còn hiệu lực từ phiên web.
    private static Grant portalGrant(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null && session.getAttribute(ONBOARDING) instanceof Grant grant
                && grant.expiresAt().isAfter(Instant.now())) return grant;
        throw GoogleOnboardingService.expired();
    }

    // Chuyển về trang đăng nhập kèm mã lỗi nếu có.
    private static ResponseEntity<Void> backToPortal(String error) {
        return redirect(error == null ? "/login" : "/login?google=" + error);
    }

    // Tạo phản hồi HTTP để chuyển trình duyệt đến đường dẫn được chỉ định.
    private static ResponseEntity<Void> redirect(String path) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).cacheControl(NO_STORE)
                .header("Referrer-Policy", "no-referrer")
                .location(URI.create(path)).build();
    }

    private record Attempt(String state, String nonce, String verifier, Instant expiresAt) implements Serializable {}
    public record PortalAvailability(boolean enabled) {}
    public record DesktopAvailability(String clientId) {}
    public record GameWebAvailability(String clientId, URI redirectUri) {}
    public record Authorization(String url) {}
    public record OnboardingEmail(String email, Instant expiresAt) {}
    public record DesktopGrant(String onboardingToken, String email, Instant onboardingExpiresAt) {
        // Trả chuỗi mô tả mà không hiển thị token hay email.
        @Override public String toString() { return "Google desktop onboarding grant"; }
    }
    public record DesktopOnboarding(@NotBlank @Pattern(regexp = "[-_A-Za-z0-9]{43}") String onboardingToken,
            @jakarta.validation.constraints.NotNull @Valid Form profile) {
        // Trả chuỗi mô tả mà không hiển thị token hay dữ liệu hồ sơ.
        @Override public String toString() { return "Google desktop onboarding submission"; }
    }
    public record GameWebCode(@NotBlank @Size(max = 2048) String code,
            @NotBlank @Pattern(regexp = "[-_A-Za-z0-9]{43}") String nonce,
            @NotBlank @Pattern(regexp = "[-._~A-Za-z0-9]{43,128}") String verifier) {
        @Override public String toString() { return "Google web authorization code"; }
    }

    public record DesktopCode(@NotBlank @Size(max = 2048) String code,
            @NotBlank @Pattern(regexp = "[-_A-Za-z0-9]{43}") String nonce,
            @NotBlank @Pattern(regexp = "[-._~A-Za-z0-9]{43,128}") String verifier,
            @NotBlank @Pattern(regexp = "http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/google/callback") String redirectUri) {}
}
