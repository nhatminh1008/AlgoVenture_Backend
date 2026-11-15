package edu.algoventure;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PasswordChangeIntegrationTest {
    private static final String PORTAL_CHANGE = "/api/auth/change-password";
    private static final String GAME_CHANGE = "/api/game/auth/change-password";
    private static final String NEW_PASSWORD = "MậtKhẩu@Mới123";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void passwordChangeRequiresSignInAndPublicResetIsDisabled() throws Exception {
        String body = changeBody("Old@Test123", NEW_PASSWORD);
        mvc.perform(post(PORTAL_CHANGE).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(GAME_CHANGE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        MockHttpSession portal = portalSession("admin@algoventure.edu", "Admin@Test123");
        for (String path : new String[] {"/password-reset-requests", "/password-reset-otp-requests",
                "/password-reset-otp-resends", "/password-reset-otp-verifications", "/password-resets"}) {
            mvc.perform(post("/api/auth" + path).session(portal).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @CsvSource({
        "admin@algoventure.edu, Admin@Test123, false",
        "instructor@algoventure.edu, Instructor@Test123, false",
        "password-change@example.test, Learner@Test123, true"
    })
    void changesOwnPasswordAndRevokesExistingPortalAndGameSessions(String email, String oldPassword, boolean learner)
            throws Exception {
        if (learner) {
            mvc.perform(post("/api/game/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("email", email, "password", oldPassword, "fullName", "Test Learner"))))
                    .andExpect(status().isCreated());
        }
        MockHttpSession portal = portalSession(email, oldPassword);
        MockHttpSession otherPortal = portalSession(email, oldPassword);
        var game = login("/api/game/auth/login", email, oldPassword).andExpect(status().isOk()).andReturn();
        String bearer = "Bearer " + json.readTree(game.getResponse().getContentAsString()).path("token").asText();
        String valid = changeBody(oldPassword, NEW_PASSWORD);
        if (learner) {
            mvc.perform(post(GAME_CHANGE).contentType(MediaType.APPLICATION_JSON).content(valid))
                    .andExpect(status().isUnauthorized());
        } else {
            mvc.perform(post(PORTAL_CHANGE).session(portal).contentType(MediaType.APPLICATION_JSON).content(valid))
                    .andExpect(status().isForbidden());
        }
        for (String rejected : new String[] {
                changeBody("Wrong@Test123", NEW_PASSWORD), changeBody(oldPassword, oldPassword),
                changeBody(oldPassword, "NoSpecial123"), changeBody(oldPassword, "É!".repeat(25)) }) {
            change(learner, portal, bearer, rejected).andExpect(status().isBadRequest());
        }
        change(learner, portal, bearer, valid).andExpect(status().isNoContent());

        mvc.perform(get("/api/auth/me").session(otherPortal)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/game/me/state").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        login("/api/auth/login", email, oldPassword).andExpect(status().isUnauthorized());
        login("/api/game/auth/login", email, oldPassword).andExpect(status().isUnauthorized());
        login("/api/auth/login", email, NEW_PASSWORD).andExpect(status().isOk());
        login("/api/game/auth/login", email, NEW_PASSWORD).andExpect(status().isOk());
    }

    private ResultActions change(boolean learner, MockHttpSession portal, String bearer, String body) throws Exception {
        var request = learner ? post(GAME_CHANGE).header("Authorization", bearer)
                : post(PORTAL_CHANGE).session(portal).with(csrf());
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String changeBody(String currentPassword, String newPassword) throws Exception {
        return json.writeValueAsString(Map.of("currentPassword", currentPassword, "newPassword", newPassword));
    }

    private MockHttpSession portalSession(String email, String password) throws Exception {
        return (MockHttpSession) login("/api/auth/login", email, password).andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    private ResultActions login(String path, String email, String password) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password)));
        return mvc.perform(path.equals("/api/auth/login") ? request.with(csrf()) : request);
    }
}
