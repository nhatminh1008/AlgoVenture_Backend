package edu.algoventure;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdminInteractionLog;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.admin-interaction-log.secret=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminInteractionLogIntegrationTest {

    private static final String PATH = "/api/admin/interaction-logs";
    private static final String ADMIN = "admin@algoventure.edu";
    private static final String INSTRUCTOR = "instructor@algoventure.edu";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    @Autowired AdminInteractionLog log;
    @Autowired JdbcTemplate db;

    @Test
    void exposesOnlyStableCodesAndGameplayFieldsEvenForHistoricalEvents() throws Exception {
        String owner = accounts.byEmail(INSTRUCTOR).id();
        String another = accounts.byEmail(ADMIN).id();
        String attempt = addEvent(owner, "move", "{\"correct\":false,\"email\":\"private@example.test\"}");
        addEvent(owner, "move", "{\"correct\":true}");
        addEvent(owner, "pause", "");
        addEvent(another, "started", "{}");

        log.run(null);
        String code = log.page(0, null).events().stream()
                .filter(event -> "move".equals(event.eventKind())).findFirst().orElseThrow().playerCode();
        assertTrue(code.matches("[0-9a-f]{64}"));
        log.registerPlayer(owner);
        log.run(null);
        assertEquals(owner, db.queryForObject(
                "SELECT user_id FROM gameplay_log_player_codes WHERE player_code = ?", String.class, code));
        assertEquals(2, log.page(0, null).events().stream().map(AdminInteractionLog.Event::playerCode).distinct().count());
        assertEquals(List.of(false, true), log.page(0, code).events().stream()
                .filter(event -> "move".equals(event.eventKind())).map(AdminInteractionLog.Event::correct).toList());
        assertNull(log.page(0, code).events().stream()
                .filter(event -> "pause".equals(event.eventKind())).findFirst().orElseThrow().correct());

        MockHttpSession admin = login(ADMIN, "Admin@Test123");
        String body = mvc.perform(get(PATH).session(admin).param("playerCode", code))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.events.length()").value(3))
                .andExpect(jsonPath("$.events[0].playerCode").value(code))
                .andReturn().getResponse().getContentAsString();
        for (String privateValue : List.of(owner, attempt, INSTRUCTOR, "private@example.test",
                "raw_event", "userId", "clientAttemptId")) {
            assertFalse(body.contains(privateValue));
        }
        assertEquals(List.of("player_code", "event_day", "lesson_id", "event_kind", "sequence_no", "correct"),
                db.queryForList("""
                        SELECT column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND table_name = 'admin_interaction_log'
                        ORDER BY ordinal_position
                        """, String.class));

        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).session(login(INSTRUCTOR, "Instructor@Test123"))).andExpect(status().isForbidden());
        mvc.perform(get(PATH).session(admin).param("playerCode", owner)).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "/" + code + "/identity").session(admin)).andExpect(status().isNotFound());
    }

    private String addEvent(String owner, String kind, String evaluation) {
        String attempt = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO learning_attempts (user_id, client_attempt_id, lesson_id, metadata, started_at, status)
                VALUES (?, ?, 'bubble', '{}', now(), 'in_progress')
                """, owner, attempt);
        db.update("""
                INSERT INTO learning_interactions
                    (user_id, client_attempt_id, sequence_no, event_id, kind, occurred_at, evaluation, raw_event)
                VALUES (?, ?, 1, ?, ?, now(), ?, ?)
                """, owner, attempt, UUID.randomUUID().toString(), kind, evaluation, "{\"userId\":\"" + owner + "\"}");
        return attempt;
    }

    private MockHttpSession login(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
}
