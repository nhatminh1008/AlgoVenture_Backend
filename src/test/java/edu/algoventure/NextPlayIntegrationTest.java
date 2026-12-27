package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class NextPlayIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired edu.algoventure.repository.FeatureToggleRepository flags;
    @Autowired ObjectMapper json;

    @Test
    void ranksOnlyEligibleLessonsAndUsesNewServerGradedHistoryOutsideTheAiCatalog() throws Exception {
        var created = mvc.perform(post("/api/game/auth/register").contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("email", UUID.randomUUID() + "@example.test",
                                "password", "Fixture@12345", "fullName", "Map suggestion QA"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        var account = json.readTree(created);
        String user = account.path("userId").asText();
        String authorization = "Bearer " + account.path("token").asText();
        jdbc.update("update feature_toggles set enabled=true where id in ('practice','adaptive')");
        jdbc.update("update algorithms set config=jsonb_set(config::jsonb, '{sortOrder}', to_jsonb('ascending'::text))::text where id='selection'");
        jdbc.update("update feature_toggles set enabled=false where id='adaptive'");
        expect(authorization, "bubble", "route");
        String exercise = "map-v1-selection-easy-ascending-1";
        mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", authorization)
                        .param("lessonId", "selection").param("difficulty", "easy").param("exerciseId", exercise))
                .andExpect(status().isNotFound());

        var completed = attempt(user, "bubble", 0, true);
        jdbc.update("""
                insert into game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds)
                values(?,?,'bubble','easy','[2,1]',60)
                """, completed, user);
        jdbc.update("""
                insert into game_stage_scores(user_id,client_attempt_id,lesson_id,stage,time_score,stars,valid_moves,
                    verified_errors,terminal,ranked,earned_at)
                values(?,?,'bubble',1,900,3,1,0,true,true,now())
                """, user, completed);
        attempt(user, "bfs", 8, false);
        expect(authorization, "selection", "route");
        mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", authorization)
                        .param("lessonId", "selection").param("difficulty", "easy")
                        .param("exerciseId", "map-v1-insertion-easy-ascending-1"))
                .andExpect(status().isNotFound());
        var issued = mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", authorization)
                        .param("lessonId", "selection").param("difficulty", "easy").param("exerciseId", exercise))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        assertEquals(exercise, jdbc.queryForObject("select map_exercise_id from game_challenges where id = ?", String.class,
                json.readTree(issued).path("clientAttemptId").asText()));

        attempt(user, "selection", 4, false);
        expect(authorization, "selection", "review_history");

        attempt(user, "selection", 8, true);
        expect(authorization, "selection", "route");

        flags.findById("adaptive").orElseThrow().setEnabled(true);
        flags.findById("practice").orElseThrow().setEnabled(false);
        mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", authorization)
                        .param("lessonId", "selection").param("difficulty", "easy").param("exerciseId", exercise))
                .andExpect(status().isNotFound());
    }

    private String attempt(String user, String lesson, int events, boolean correct) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                insert into learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,status,event_count)
                values(?,?,?,'{"source":"map","mode":"play","difficulty":"easy"}',clock_timestamp(),clock_timestamp(),'completed',?)
                """, user, id, lesson, events);
        for (int seq = 1; seq <= events; seq++)
            jdbc.update("""
                    insert into learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,
                        received_at,raw_event,evaluation)
                    values(?,?,?,?,'action',clock_timestamp(),clock_timestamp(),'{}',?)
                    """, user, id, seq, UUID.randomUUID().toString(),
                    "{\"firstResponse\":true,\"serverVerified\":true,\"inputVerified\":true,\"correct\":" + correct + "}");
        return id;
    }

    private void expect(String authorization, String lesson, String reason) throws Exception {
        var result = mvc.perform(get("/api/game/me/next-play").header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        var suggestion = json.readTree(result);
        assertEquals(lesson, suggestion.path("lessonId").asText(), suggestion.toString());
        assertEquals(reason, suggestion.path("reasonCode").asText(), suggestion.toString());
        assertEquals(0, suggestion.path("level").asInt(), suggestion.toString());
    }
}
