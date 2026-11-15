package edu.algoventure.controller;

import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.GoogleOpenId;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.security.PortalSession;
import edu.algoventure.service.GoogleAccountService;
import edu.algoventure.service.GoogleOnboardingService;
import edu.algoventure.service.GoogleOnboardingService.Form;
import edu.algoventure.service.GoogleOnboardingService.Grant;
import edu.algoventure.service.RegistrationRateLimiter;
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
    private final RegistrationRateLimiter rateLimiter;

    @GetMapping("/api/auth/google")
    public ResponseEntity<PortalAvailability> portalStatus() {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new PortalAvailability(google.portalEnabled()));
    }

    @PostMapping("/api/auth/google/start")
    public ResponseEntity<Authorization> startPortal(HttpServletRequest request) {
        var attempt = new Attempt(GoogleOpenId.newSecret(), GoogleOpenId.newSecret(), GoogleOpenId.newSecret(),
                Instant.now().plus(LIFETIME));
        String url = google.portalAuthorizationUrl(attempt.state(), attempt.nonce(), attempt.verifier());
        rateLimiter.check("google-portal", request.getRemoteAddr(), 60);
        var session = request.getSession();
        session.removeAttribute(ONBOARDING);
        session.setAttribute(ATTEMPT, attempt);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new Authorization(url));
    }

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

    @GetMapping("/api/auth/google/onboarding")
    public ResponseEntity<OnboardingEmail> portalOnboarding(HttpServletRequest request) {
        var grant = portalGrant(request);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new OnboardingEmail(grant.email(), grant.expiresAt()));
    }

    @PostMapping("/api/auth/google/onboarding")
    public ResponseEntity<Void> finishPortal(@Valid @RequestBody Form form, HttpServletRequest request) {
        var grant = portalGrant(request);
        rateLimiter.check("google-p-form", request.getRemoteAddr(), 60);
        onboarding.complete(grant.onboardingToken(), form, true);
        request.getSession(false).removeAttribute(ONBOARDING);
        return ResponseEntity.noContent().cacheControl(NO_STORE).build();
    }

    @GetMapping("/api/game/auth/google")
    public ResponseEntity<DesktopAvailability> desktopStatus() {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new DesktopAvailability(google.desktopClientId()));
    }

    @PostMapping("/api/game/auth/google")
    public ResponseEntity<?> desktopLogin(@Valid @RequestBody DesktopCode code, HttpServletRequest request) {
        rateLimiter.check("google-desktop", request.getRemoteAddr(), 60);
        var identity = google.exchangeDesktop(code.code(), code.verifier(), code.nonce(), code.redirectUri());
        var account = accounts.signIn(identity, false);
        if (account == null) {
            var grant = onboarding.start(identity, false);
            return ResponseEntity.accepted().cacheControl(NO_STORE)
                    .body(new DesktopGrant(grant.onboardingToken(), grant.email(), grant.expiresAt()));
        }
        return ResponseEntity.ok().cacheControl(NO_STORE).body(tokens.issueToken(account));
    }

    @PostMapping("/api/game/auth/google/onboarding")
    public ResponseEntity<?> finishDesktop(@Valid @RequestBody DesktopOnboarding form, HttpServletRequest request) {
        rateLimiter.check("google-u-form", request.getRemoteAddr(), 60);
        var account = onboarding.complete(form.onboardingToken(), form.profile(), false);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(tokens.issueToken(account));
    }

    private static Grant portalGrant(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null && session.getAttribute(ONBOARDING) instanceof Grant grant
                && grant.expiresAt().isAfter(Instant.now())) return grant;
        throw GoogleOnboardingService.expired();
    }

    private static ResponseEntity<Void> backToPortal(String error) {
        return redirect(error == null ? "/login" : "/login?google=" + error);
    }

    private static ResponseEntity<Void> redirect(String path) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).cacheControl(NO_STORE)
                .header("Referrer-Policy", "no-referrer")
                .location(URI.create(path)).build();
    }

    private record Attempt(String state, String nonce, String verifier, Instant expiresAt) implements Serializable {}
    public record PortalAvailability(boolean enabled) {}
    public record DesktopAvailability(String clientId) {}
    public record Authorization(String url) {}
    public record OnboardingEmail(String email, Instant expiresAt) {}
    public record DesktopGrant(String onboardingToken, String email, Instant onboardingExpiresAt) {
        @Override public String toString() { return "Google desktop onboarding grant"; }
    }
    public record DesktopOnboarding(@NotBlank @Pattern(regexp = "[-_A-Za-z0-9]{43}") String onboardingToken,
            @jakarta.validation.constraints.NotNull @Valid Form profile) {
        @Override public String toString() { return "Google desktop onboarding submission"; }
    }
    public record DesktopCode(@NotBlank @Size(max = 2048) String code,
            @NotBlank @Pattern(regexp = "[-_A-Za-z0-9]{43}") String nonce,
            @NotBlank @Pattern(regexp = "[-._~A-Za-z0-9]{43,128}") String verifier,
            @NotBlank @Pattern(regexp = "http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/google/callback") String redirectUri) {}
}
