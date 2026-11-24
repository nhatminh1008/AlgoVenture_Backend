package edu.algoventure.integration;

import edu.algoventure.exception.ApplicationException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class GoogleOpenId {
    private static final String ISSUER = "https://accounts.google.com";
    private static final String CALLBACK_PATH = "/api/auth/google/callback";
    private static final String GAME_WEB_CALLBACK_PATH = "/google-callback.html";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Client portal;
    private final Client desktop;
    private final Client gameWeb;
    private final URI portalRedirect;
    private final URI gameWebRedirect;
    private final RestClient tokens;
    private final NimbusJwtDecoder decoder;

    public GoogleOpenId(@Value("${app.auth.google.portal-client-id:}") String portalId,
            @Value("${app.auth.google.portal-client-secret:}") String portalSecret,
            @Value("${app.auth.google.portal-redirect-uri}") String redirect,
            @Value("${app.auth.google.desktop-client-id:}") String desktopId,
            @Value("${app.auth.google.desktop-client-secret:}") String desktopSecret,
            @Value("${app.auth.google.game-web-client-id:}") String gameWebId,
            @Value("${app.auth.google.game-web-client-secret:}") String gameWebSecret,
            @Value("${app.auth.google.game-web-redirect-uri:}") String gameWebRedirect) {
        portal = new Client(portalId.strip(), portalSecret.strip());
        desktop = new Client(desktopId.strip(), desktopSecret.strip());
        gameWeb = new Client(gameWebId.strip(), gameWebSecret.strip());
        portalRedirect = portal.enabled() ? validatePortalRedirect(URI.create(redirect.strip())) : null;
        this.gameWebRedirect = gameWeb.enabled() && !gameWebRedirect.isBlank()
                ? validateRedirect(URI.create(gameWebRedirect.strip()), GAME_WEB_CALLBACK_PATH, "GOOGLE_GAME_WEB_REDIRECT_URI")
                : null;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(7));
        tokens = RestClient.builder().requestFactory(factory).build();
        decoder = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                .restOperations(new RestTemplate(factory)).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
    }

    public boolean portalEnabled() { return portal.enabled(); }

    public String desktopClientId() { return desktop.enabled() ? desktop.id() : null; }

    public String gameWebClientId() { return gameWebRedirect != null ? gameWeb.id() : null; }

    public URI gameWebRedirect() { return gameWebRedirect; }

    public String portalAuthorizationUrl(String state, String nonce, String verifier) {
        requireEnabled(portal);
        return UriComponentsBuilder.fromUriString(ISSUER + "/o/oauth2/v2/auth")
                .queryParam("client_id", portal.id())
                .queryParam("response_type", "code")
                .queryParam("scope", "openid email")
                .queryParam("redirect_uri", "{redirect}")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge_method", "S256")
                .queryParam("code_challenge", challenge(verifier))
                .queryParam("prompt", "select_account")
                .encode().buildAndExpand(Map.of("redirect", portalRedirect.toString())).toUriString();
    }

    public Identity exchangePortal(String code, String verifier, String nonce) {
        return exchange(portal, portalRedirect, code, verifier, nonce);
    }

    public Identity exchangeDesktop(String code, String verifier, String nonce, String redirect) {
        URI loopback = URI.create(redirect);
        if (loopback.getPort() > 65535) throw invalid();
        return exchange(desktop, loopback, code, verifier, nonce);
    }

    public Identity exchangeGameWeb(String code, String verifier, String nonce) {
        if (gameWebRedirect == null)
            throw ApplicationException.serviceUnavailable("Đăng nhập Google trên web chưa được cấu hình.");
        return exchange(gameWeb, gameWebRedirect, code, verifier, nonce);
    }

    private Identity exchange(Client client, URI redirect, String code, String verifier, String nonce) {
        requireEnabled(client);
        if (code == null || code.isBlank() || code.length() > 2048) throw invalid();
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", client.id());
        form.add("client_secret", client.secret());
        form.add("redirect_uri", redirect.toString());
        form.add("code", code);
        form.add("code_verifier", verifier);
        try {
            var result = tokens.post().uri("https://oauth2.googleapis.com/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Map.class);
            if (result == null || !(result.get("id_token") instanceof String idToken)) throw invalid();
            return verifiedIdentity(decoder.decode(idToken), client.id(), nonce);
        } catch (JwtException | RestClientException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    static Identity verifiedIdentity(Jwt claims, String clientId, String nonce) {
        String subject = claims.getSubject();
        String email = claims.getClaimAsString("email");
        String authorizedParty = claims.getClaimAsString("azp");
        if (!java.util.List.of(clientId).equals(claims.getAudience())
                || (authorizedParty != null && !clientId.equals(authorizedParty))
                || claims.getExpiresAt() == null || !same(nonce, claims.getClaimAsString("nonce"))
                || !Boolean.TRUE.equals(claims.getClaimAsBoolean("email_verified"))
                || subject == null || subject.isBlank() || subject.length() > 255
                || email == null || email.length() > 254) throw invalid();

        email = email.toLowerCase(Locale.ROOT);
        int at = email.indexOf('@');
        String domain = email.substring(at + 1);
        if (at <= 0 || at != email.lastIndexOf('@') || domain.isBlank()
                || (!domain.equals("gmail.com") && !domain.equals("googlemail.com")
                    && !domain.equalsIgnoreCase(claims.getClaimAsString("hd")))) throw invalid();
        return new Identity(subject, email);
    }

    public static String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static boolean same(String left, String right) {
        return left != null && right != null && MessageDigest.isEqual(
                left.getBytes(StandardCharsets.US_ASCII), right.getBytes(StandardCharsets.US_ASCII));
    }

    private static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static URI validatePortalRedirect(URI uri) {
        return validateRedirect(uri, CALLBACK_PATH, "GOOGLE_PORTAL_REDIRECT_URI");
    }

    private static URI validateRedirect(URI uri, String path, String property) {
        String host = uri.getHost();
        boolean loopback = "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host);
        if (host == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !path.equals(uri.getRawPath())
                || !("https".equals(uri.getScheme()) || (loopback && "http".equals(uri.getScheme())))) {
            throw new IllegalArgumentException(property + " must point to " + path + " over HTTPS or local HTTP.");
        }
        return uri;
    }

    private static void requireEnabled(Client client) {
        if (!client.enabled()) throw ApplicationException.serviceUnavailable("Đăng nhập Google chưa được cấu hình.");
    }

    private static ApplicationException invalid() {
        return ApplicationException.authenticationFailed("Không thể xác thực tài khoản Google. Vui lòng thử lại.");
    }

    private record Client(String id, String secret) {
        boolean enabled() { return !id.isEmpty() && !secret.isEmpty(); }
    }

    public record Identity(String subject, String email) {}
}
