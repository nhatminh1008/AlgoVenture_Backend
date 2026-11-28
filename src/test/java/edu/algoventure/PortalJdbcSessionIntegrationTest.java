package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.util.UriComponentsBuilder;

class PortalJdbcSessionIntegrationTest {
    private static final String ADMIN_LOGIN = """
            {"email":"admin@algoventure.edu","password":"Admin@Test123"}
            """;

    @TempDir Path jwtDirectory;

    @Test
    void portalSessionSurvivesRestartWhileGameStillUsesBearerAuthentication() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            String sessionCookie;
            String bearerToken;
            String googleCookie;
            String googleState;
            try (var first = startBackend()) {
                String origin = origin(first);
                var json = first.getBean(ObjectMapper.class);
                var anonymous = send(client, request(origin, "/api/auth/me").GET());
                assertEquals(401, anonymous.statusCode());
                assertFalse(hasSessionCookie(anonymous));
                var legacy = send(client, request(origin, "/api/auth/me")
                        .header("Cookie", "JSESSIONID=" + "A".repeat(32)).GET());
                assertEquals(401, legacy.statusCode());

                var csrf = send(client, request(origin, "/api/auth/csrf").GET());
                var login = send(client, withCsrf(request(origin, "/api/auth/login"), csrf, json, "")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(ADMIN_LOGIN)));
                assertEquals(200, login.statusCode());
                String setCookie = cookieHeader(login, "JSESSIONID");
                assertTrue(setCookie.contains("HttpOnly"));
                assertTrue(setCookie.contains("Secure"));
                assertTrue(setCookie.contains("SameSite=Lax"));
                sessionCookie = setCookie.split(";", 2)[0];
                int timeout = first.getBean(JdbcTemplate.class).queryForObject(
                        "SELECT max_inactive_interval FROM spring_session WHERE session_id = ?",
                        Integer.class, sessionCookie.substring("JSESSIONID=".length()));
                assertEquals(Duration.ofHours(8).toSeconds(), timeout);

                var google = send(client, withCsrf(request(origin, "/api/auth/google/start"), csrf, json, "")
                        .POST(HttpRequest.BodyPublishers.noBody()));
                assertEquals(200, google.statusCode());
                googleCookie = cookieHeader(google, "JSESSIONID").split(";", 2)[0];
                googleState = UriComponentsBuilder.fromUriString(json.readTree(google.body()).get("url").asText())
                        .build().getQueryParams().getFirst("state");
                assertEquals(1, storedGoogleAttempts(first, googleCookie));

                var gameLogin = send(client, request(origin, "/api/game/auth/login")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(ADMIN_LOGIN)));
                assertEquals(200, gameLogin.statusCode());
                assertFalse(hasSessionCookie(gameLogin));
                bearerToken = "Bearer " + json.readTree(gameLogin.body()).get("token").asText();
            }

            try (var second = startBackend()) {
                String origin = origin(second);
                var json = second.getBean(ObjectMapper.class);
                var current = send(client, request(origin, "/api/auth/me").header("Cookie", sessionCookie).GET());
                assertEquals(200, current.statusCode());
                assertEquals("admin", json.readTree(current.body()).get("role").asText());
                var serverFailure = send(client, request(origin, "/api/admin/session-error-check")
                        .header("Cookie", sessionCookie).GET());
                assertEquals(500, serverFailure.statusCode());
                assertEquals(500, json.readTree(serverFailure.body()).path("status").asInt());
                assertFalse(serverFailure.body().contains("Simulated data source failure"));
                assertEquals(403, send(client, request(origin, "/error").header("Cookie", sessionCookie).GET())
                        .statusCode());
                assertEquals(403, send(client, request(origin, "/api/instructor/assignment-templates")
                        .header("Cookie", sessionCookie).GET()).statusCode());
                assertEquals(200, send(client, request(origin, "/api/auth/me").header("Cookie", sessionCookie).GET())
                        .statusCode());
                // A cancelled OAuth callback exercises saved state without contacting Google.
                var callback = send(client, request(origin, "/api/auth/google/callback?error=access_denied&state=" + googleState)
                        .header("Cookie", googleCookie).GET());
                assertEquals(303, callback.statusCode());
                assertEquals(0, storedGoogleAttempts(second, googleCookie));
                assertEquals(401, send(client, request(origin, "/api/game/curriculum")
                        .header("Cookie", sessionCookie).GET()).statusCode());
                assertEquals(401, send(client, request(origin, "/api/auth/me")
                        .header("Authorization", bearerToken).GET()).statusCode());

                var missingCsrf = send(client, request(origin, "/api/auth/logout")
                        .header("Cookie", sessionCookie).POST(HttpRequest.BodyPublishers.noBody()));
                assertEquals(403, missingCsrf.statusCode());

                var csrf = send(client, request(origin, "/api/auth/csrf").header("Cookie", sessionCookie).GET());
                var logout = send(client, withCsrf(request(origin, "/api/auth/logout"), csrf, json, sessionCookie + "; ")
                        .POST(HttpRequest.BodyPublishers.noBody()));
                assertEquals(204, logout.statusCode());
                assertEquals(401, send(client, request(origin, "/api/auth/me")
                        .header("Cookie", sessionCookie).GET()).statusCode());

                var game = send(client, request(origin, "/api/game/curriculum")
                        .header("Authorization", bearerToken).GET());
                assertEquals(200, game.statusCode());
                assertFalse(hasSessionCookie(game));

                var expiredLogin = send(client, withCsrf(request(origin, "/api/auth/login"), csrf, json, "")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(ADMIN_LOGIN)));
                assertEquals(200, expiredLogin.statusCode());
                String expired = cookieHeader(expiredLogin, "JSESSIONID").split(";", 2)[0];
                var db = second.getBean(JdbcTemplate.class);
                assertEquals(1, db.update("UPDATE spring_session SET last_access_time = 0, expiry_time = 0 WHERE session_id = ?",
                        expired.substring("JSESSIONID=".length())));
                assertEquals(401, send(client, request(origin, "/api/auth/me").header("Cookie", expired).GET()).statusCode());
            }
        }
    }

    private ServletWebServerApplicationContext startBackend() {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(AlgoVentureApplication.class)
                .sources(ErrorProbe.class)
                .profiles("test")
                .run("--spring.autoconfigure.exclude=", "--server.address=127.0.0.1", "--server.port=0",
                        "--server.servlet.session.cookie.secure=true",
                        "--app.auth.google.portal-client-id=portal-test", "--app.auth.google.portal-client-secret=test",
                        "--app.auth.game-jwt.local-directory=" + jwtDirectory);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ErrorProbe {
        @Bean
        RouterFunction<ServerResponse> sessionErrorProbe() {
            return RouterFunctions.route().GET("/api/admin/session-error-check", request -> {
                throw new DataAccessResourceFailureException("Simulated data source failure");
            }).build();
        }
    }

    private static int storedGoogleAttempts(ServletWebServerApplicationContext backend, String cookie) {
        return backend.getBean(JdbcTemplate.class).queryForObject("""
                SELECT COUNT(*) FROM spring_session_attributes a JOIN spring_session s ON s.primary_id = a.session_primary_id
                WHERE s.session_id = ? AND a.attribute_name = 'edu.algoventure.controller.GoogleAuthController.attempt'
                """, Integer.class, cookie.substring("JSESSIONID=".length()));
    }

    private static String origin(ServletWebServerApplicationContext backend) {
        return "http://127.0.0.1:" + backend.getWebServer().getPort();
    }

    private static HttpRequest.Builder request(String origin, String path) {
        return HttpRequest.newBuilder(URI.create(origin + path)).timeout(Duration.ofSeconds(15));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest.Builder withCsrf(HttpRequest.Builder request, HttpResponse<String> csrf,
            ObjectMapper json, String cookiePrefix) throws Exception {
        assertEquals(200, csrf.statusCode());
        var token = json.readTree(csrf.body());
        return request.header("Cookie", cookiePrefix + cookieHeader(csrf, "XSRF-TOKEN").split(";", 2)[0])
                .header(token.get("headerName").asText(), token.get("token").asText());
    }

    private static String cookieHeader(HttpResponse<?> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith(name + "=")).findFirst().orElseThrow();
    }

    private static boolean hasSessionCookie(HttpResponse<?> response) {
        return response.headers().allValues("Set-Cookie").stream().anyMatch(cookie -> cookie.startsWith("JSESSIONID="));
    }
}
