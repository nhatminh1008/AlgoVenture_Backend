package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.integration.GoogleOpenId;
import edu.algoventure.integration.GoogleOpenId.Identity;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.service.AccountService;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GoogleLoginIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService users;
    @Autowired AccountRepository accounts;
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;
    @MockitoBean GoogleOpenId google;
    private static final String PASSWORD = "Username@Fixture2026";
    private static final String LOOPBACK = "http://127.0.0.1:53682/google/callback";

    @Test
    void gameWebUsesItsOwnGoogleConfigurationAndIssuesAGameToken() throws Exception {
        String path = "/api/game/auth/google/web";
        String redirect = "https://game.test/google-callback.html";
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.clientId").doesNotExist());
        when(google.gameWebClientId()).thenReturn("game-web-client");
        when(google.gameWebRedirect()).thenReturn(java.net.URI.create(redirect));
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value("game-web-client"))
                .andExpect(jsonPath("$.redirectUri").value(redirect));

        String nonce = "n".repeat(43);
        String verifier = "v".repeat(43);
        mvc.perform(post(path).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "web-code", "nonce", nonce, "verifier", "invalid"))))
                .andExpect(status().isBadRequest());
        verify(google, never()).exchangeGameWeb(anyString(), anyString(), anyString());

        String email = freshEmail();
        String userId = create(email, UserRole.LEARNER, UserStatus.ACTIVE);
        when(google.exchangeGameWeb("web-code", verifier, nonce)).thenReturn(new Identity("web-" + userId, email));
        var signedIn = mvc.perform(post(path).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "web-code", "nonce", nonce, "verifier", verifier))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(userId)).andReturn();
        String jwt = json.readTree(signedIn.getResponse().getContentAsString()).path("token").asText();
        mvc.perform(get("/api/game/me/state").header("Authorization", "Bearer " + jwt)).andExpect(status().isOk());
    }

    @Test
    void portalCallbackBindsStateCreatesStaffSessionAndCannotReplay() throws Exception {
        var email = freshEmail();
        var id = create(email, UserRole.INSTRUCTOR, UserStatus.ACTIVE);
        var identity = new Identity("sub-" + id, email);
        var attempt = new AtomicReference<String[]>();
        when(google.portalAuthorizationUrl(anyString(), anyString(), anyString())).thenAnswer(call -> {
            attempt.set(new String[] {call.getArgument(0), call.getArgument(1), call.getArgument(2)});
            return "https://accounts.google.com/o/oauth2/v2/auth";
        });
        when(google.exchangePortal(eq("provider-code"), anyString(), anyString())).thenReturn(identity);

        mvc.perform(post("/api/auth/google/start")).andExpect(status().isForbidden());
        var started = mvc.perform(post("/api/auth/google/start").with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").exists()).andReturn();
        var session = (MockHttpSession) started.getRequest().getSession(false);
        assertNotNull(session);
        String originalSession = session.getId();
        mvc.perform(get("/api/auth/google/callback").session(session)
                        .param("state", "incorrect-state").param("code", "provider-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/login?google=failed"));

        mvc.perform(get("/api/auth/google/callback").session(session)
                        .param("state", attempt.get()[0]).param("code", "provider-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/login"));
        assertNotEquals(originalSession, session.getId());
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("instructor"));
        mvc.perform(get("/api/admin/users").session(session)).andExpect(status().isForbidden());
        assertEquals(identity.subject(), accounts.findById(id).orElseThrow().getGoogleSubject());

        mvc.perform(get("/api/auth/google/callback").session(session)
                        .param("state", attempt.get()[0]).param("code", "provider-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/login?google=failed"));
        verify(google, times(1)).exchangePortal("provider-code", attempt.get()[2], attempt.get()[1]);
    }

    @Test
    void existingLearnerKeepsProgressWithGoogleAndUsername() throws Exception {
        String email = freshEmail();
        String id = create(email, UserRole.LEARNER, UserStatus.ACTIVE);
        String username = freshUsername();
        users.initializeUsername(id, username.toUpperCase(java.util.Locale.ROOT));
        db.update("""
                INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
                VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)
                """, UUID.randomUUID().toString(), id, "linear");
        var identity = new Identity("sub-" + id, email);
        var passwordSignIn = mvc.perform(post("/api/game/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", username.toUpperCase(), "password", PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(id)).andReturn();
        var passwordJwt = json.readTree(passwordSignIn.getResponse().getContentAsString()).path("token").asText();
        mvc.perform(get("/api/game/me/state").header("Authorization", "Bearer " + passwordJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completed.linear").value(true));
        when(google.exchangeDesktop(eq("first-code"), anyString(), anyString(), anyString())).thenReturn(identity);
        var signedIn = mvc.perform(post("/api/game/auth/google").contentType("application/json")
                        .content(desktopCode("first-code", "http://127.0.0.1:53682/google/callback")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(id))
                .andExpect(jsonPath("$.role").value("LEARNER")).andReturn();
        String jwt = json.readTree(signedIn.getResponse().getContentAsString()).path("token").asText();
        mvc.perform(get("/api/game/me/state").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completed.linear").value(true));
        mvc.perform(get("/api/game/auth/username").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(username));

        when(google.exchangeDesktop(eq("different-code"), anyString(), anyString(), anyString()))
                .thenReturn(new Identity("different-subject", email));
        mvc.perform(post("/api/game/auth/google").contentType("application/json")
                        .content(desktopCode("different-code", "http://127.0.0.1:53682/google/callback")))
                .andExpect(status().isUnauthorized());
        assertEquals(identity.subject(), accounts.findById(id).orElseThrow().getGoogleSubject());

        mvc.perform(post("/api/game/auth/google").contentType("application/json")
                        .content(desktopCode("invalid-redirect", "https://example.test/google/callback")))
                .andExpect(status().isBadRequest());
        verify(google, never()).exchangeDesktop(eq("invalid-redirect"), anyString(), anyString(), anyString());
    }

    @Test
    void newGoogleDesktopAccountRequiresProfileAndConsumesGrantOnce() throws Exception {
        String email = freshEmail();
        String username = freshUsername();
        String existingId = create(freshEmail(), UserRole.LEARNER, UserStatus.ACTIVE);
        String reserved = freshUsername();
        users.initializeUsername(existingId, reserved);
        when(google.exchangeDesktop(eq("new-desktop"), anyString(), anyString(), anyString()))
                .thenReturn(new Identity("desktop-sub-" + email, email));
        var pending = mvc.perform(post("/api/game/auth/google").contentType("application/json")
                        .content(desktopCode("new-desktop", LOOPBACK)))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.token").doesNotExist()).andReturn();
        assertFalse(accounts.existsByEmail(email));
        String grant = json.readTree(pending.getResponse().getContentAsString()).path("onboardingToken").asText();
        completeDesktop(grant, reserved).andExpect(status().isConflict());
        UUID guestTrial = UUID.randomUUID();
        var guestProfile = new HashMap<String, Object>(profile(username));
        guestProfile.put("guestTrial", Map.of("id", guestTrial, "completedLevels", 7));
        var signedIn = mvc.perform(post("/api/game/auth/google/onboarding").contentType("application/json")
                .content(json.writeValueAsString(Map.of("onboardingToken", grant, "profile", guestProfile))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("LEARNER"))
                .andExpect(jsonPath("$.email").value(email)).andReturn();
        var session = json.readTree(signedIn.getResponse().getContentAsString());
        String id = session.path("userId").asText();
        String token = "Bearer " + session.path("token").asText();
        mvc.perform(get("/api/game/me/state").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestBubbleTrialId").value(guestTrial.toString()))
                .andExpect(jsonPath("$.bubbleDifficulties", org.hamcrest.Matchers.contains("easy", "medium", "hard")))
                .andExpect(jsonPath("$.mapEasyPassedLessonIds", org.hamcrest.Matchers.contains("bubble")))
                .andExpect(jsonPath("$.mapPassedDifficulties.bubble", org.hamcrest.Matchers.containsInAnyOrder("easy", "medium", "hard")))
                .andExpect(jsonPath("$.unlockedLessonIds", org.hamcrest.Matchers.contains("bubble", "selection")))
                .andExpect(jsonPath("$.unlockedTopicIds").isEmpty());
        mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token)
                        .param("lessonId", "selection").param("difficulty", "easy"))
                .andExpect(status().isCreated());
        var account = accounts.findById(id).orElseThrow();
        assertEquals(username, account.getUsername());
        assertEquals("Google Person", account.getName());
        assertEquals("Fixture Address", account.getAddress());
        assertEquals("1999-06-15", account.getDateOfBirth().toString());
        assertTrue(passwords.matches(PASSWORD, account.getPasswordHash()));
        completeDesktop(grant, freshUsername()).andExpect(status().isBadRequest());
    }

    @Test
    void portalOnboardingOffersVerifiedEmailAndCannotGrantStaffAccess() throws Exception {
        String email = freshEmail();
        String username = freshUsername();
        var state = new AtomicReference<String>();
        when(google.portalAuthorizationUrl(anyString(), anyString(), anyString())).thenAnswer(call -> {
            state.set(call.getArgument(0));
            return "https://accounts.google.com/o/oauth2/v2/auth";
        });
        when(google.exchangePortal(eq("new-portal"), anyString(), anyString()))
                .thenReturn(new Identity("portal-sub-" + email, email));
        var started = mvc.perform(post("/api/auth/google/start").with(csrf())).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) started.getRequest().getSession(false);
        mvc.perform(get("/api/auth/google/callback").session(session)
                        .param("state", state.get()).param("code", "new-portal"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/google-onboarding"));
        mvc.perform(get("/api/auth/google/onboarding").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.onboardingToken").doesNotExist());
        mvc.perform(post("/api/auth/google/onboarding").session(session)
                        .contentType("application/json").content(json.writeValueAsString(profile(username))))
                .andExpect(status().isForbidden());
        var weakProfile = new HashMap<>(profile(username));
        weakProfile.put("password", "GoogleLearner!");
        mvc.perform(post("/api/auth/google/onboarding").session(session).with(csrf())
                        .contentType("application/json").content(json.writeValueAsString(weakProfile)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("chữ số")));
        assertFalse(accounts.existsByEmail(email));
        mvc.perform(post("/api/auth/google/onboarding").session(session).with(csrf())
                        .contentType("application/json").content(json.writeValueAsString(profile(username))))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertEquals(UserRole.LEARNER, accounts.findByEmail(email).orElseThrow().getRole());
    }

    @Test
    void portalProfileKeepsCreatedUsernameAndCannotChangeIdentifiers() throws Exception {
        String email = freshEmail();
        String username = freshUsername();
        String id = create(email, UserRole.ADMIN, UserStatus.ACTIVE);
        users.initializeUsername(id, username);
        var session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(put("/api/profile").session(session).with(csrf()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "name", "Google Test", "username", username))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(username));
        var signedIn = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", username, "password", PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.role").value("admin")).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/admin/users").session(signedIn)).andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions completeDesktop(String token, String username) throws Exception {
        return mvc.perform(post("/api/game/auth/google/onboarding").contentType("application/json")
                .content(json.writeValueAsString(Map.of("onboardingToken", token, "profile", profile(username)))));
    }

    private static Map<String, String> profile(String username) {
        return Map.of("username", username, "password", PASSWORD, "fullName", "Google Person",
                "dateOfBirth", "1999-06-15", "phone", "0901234567", "address", "Fixture Address");
    }

    @Test
    void portalDoesNotCreateLearnerSessionOrLinkLearner() throws Exception {
        String email = freshEmail();
        String id = create(email, UserRole.LEARNER, UserStatus.ACTIVE);
        var state = new AtomicReference<String>();
        when(google.portalAuthorizationUrl(anyString(), anyString(), anyString())).thenAnswer(call -> {
            state.set(call.getArgument(0));
            return "https://accounts.google.com/o/oauth2/v2/auth";
        });
        when(google.exchangePortal(eq("learner-code"), anyString(), anyString()))
                .thenReturn(new Identity("sub-" + id, email));
        var started = mvc.perform(post("/api/auth/google/start").with(csrf())).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) started.getRequest().getSession(false);

        mvc.perform(get("/api/auth/google/callback").session(session)
                        .param("state", state.get()).param("code", "learner-code"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/login?google=failed"));
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertNull(accounts.findById(id).orElseThrow().getGoogleSubject());
    }

    private String create(String email, UserRole role, UserStatus status) {
        String id = UUID.randomUUID().toString();
        users.create(id, email, "Google Test", passwords.encode(PASSWORD), role, status);
        return id;
    }

    private static String freshEmail() {
        return "google-qa-" + UUID.randomUUID() + "@gmail.com";
    }

    private static String freshUsername() {
        return "qa-" + UUID.randomUUID().toString().substring(0, 12);
    }

    private String desktopCode(String code, String redirectUri) throws Exception {
        return json.writeValueAsString(Map.of("code", code, "verifier", "a".repeat(43),
                "nonce", "b".repeat(43), "redirectUri", redirectUri));
    }
}
