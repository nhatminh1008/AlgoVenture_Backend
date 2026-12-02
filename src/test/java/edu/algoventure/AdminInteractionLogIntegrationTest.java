package edu.algoventure;

import com.fasterxml.jackson.databind.ObjectMapper;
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
    @Autowired AdminInteractionLog log;
    @Autowired JdbcTemplate db;

    @Test
    void exposesOnlyStableCodesAndGameplayFieldsEvenForHistoricalEvents() throws Exception {
        String owner = registerLearner();
        String another = registerLearner();
        String unrelated = registerLearner();
        String attempt = addEvent(owner, "move", "{\"correct\":false,\"email\":\"private@example.test\"}");
        addEvent(owner, "move", "{\"correct\":true}");
        addEvent(owner, "pause", "");
        addEvent(another, "started", "{}");
        addEvent(unrelated, "move", "{}");

        log.run(null);
        String code = playerCode(owner);
        String anotherCode = playerCode(another);
        assertTrue(code.matches("[0-9a-f]{64}"));
        assertNotEquals(code, anotherCode);
        log.registerPlayer(owner);
        log.run(null);
        assertEquals(code, playerCode(owner));
        assertEquals(List.of("started"), log.page(0, anotherCode, null, null).events().stream()
                .map(AdminInteractionLog.Event::eventKind).toList());
        var ownerEvents = log.page(0, code, null, null).events();
        assertEquals(3, ownerEvents.size());
        assertEquals(List.of(false, true), ownerEvents.stream()
                .filter(event -> "move".equals(event.eventKind())).map(AdminInteractionLog.Event::correct).toList());
        assertNull(ownerEvents.stream()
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

    @Test
    void filtersInclusiveVietnamReceiptDays() throws Exception {
        String owner = registerLearner();
        addEventOn(owner, "2026-11-30T16:59:59Z");
        addEventOn(owner, "2026-11-30T17:00:00Z");
        addEventOn(owner, "2026-12-01T23:59:59+07:00");
        addEventOn(owner, "2026-12-01T17:00:00Z");
        log.registerPlayer(owner);

        MockHttpSession admin = login(ADMIN, "Admin@Test123");
        String code = playerCode(owner);
        String day = "2026-12-01";
        mvc.perform(get(PATH).session(admin).param("playerCode", code).param("fromDate", day).param("toDate", day))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].eventDay").value(day))
                .andExpect(jsonPath("$.events[1].eventDay").value(day))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get(PATH).session(admin).param("playerCode", code).param("fromDate", day))
                .andExpect(status().isOk()).andExpect(jsonPath("$.events.length()").value(3))
                .andExpect(jsonPath("$.events[0].eventDay").value("2026-12-02"));
        mvc.perform(get(PATH).session(admin).param("playerCode", code).param("toDate", day))
                .andExpect(status().isOk()).andExpect(jsonPath("$.events.length()").value(3))
                .andExpect(jsonPath("$.events[2].eventDay").value("2026-11-30"));
        mvc.perform(get(PATH).session(admin).param("fromDate", "2026-12-02").param("toDate", day))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PATH).session(admin).param("fromDate", "invalid"))
                .andExpect(status().isBadRequest());
    }

    private void addEventOn(String owner, String receivedAt) {
        String attempt = addEvent(owner, "started", "{}");
        db.update("""
                UPDATE learning_interactions SET received_at = CAST(? AS timestamptz)
                WHERE user_id = ? AND client_attempt_id = ?
                """, receivedAt, owner, attempt);
    }

    private String registerLearner() throws Exception {
        var response = mvc.perform(post("/api/game/auth/register")
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "email", UUID.randomUUID() + "@example.test",
                        "password", "Learner@12345", "fullName", "Interaction log learner"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("userId").asText();
    }

    private String playerCode(String userId) {
        return db.queryForObject("SELECT player_code FROM gameplay_log_player_codes WHERE user_id = ?",
                String.class, userId);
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
