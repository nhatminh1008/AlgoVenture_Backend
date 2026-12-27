package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.integration.CompletionGateway;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CompletionRecommendationIntegrationTest {
    private static final String BASE = "/api/game/me/completion-recommendations";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired edu.algoventure.repository.FeatureToggleRepository flags;
    @Autowired ObjectMapper json;
    @MockitoBean CompletionGateway gateway;
    private String token;
    private String user;

    @BeforeEach
    void registerLearner() throws Exception {
        jdbc.update("UPDATE algorithms SET difficulty='Hard' WHERE id='bubble'");
        jdbc.update("update feature_toggles set enabled=true where id='adaptive'");
        var registration = json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", UUID.randomUUID()+"@example.test", "password", "Fixture@12345",
                        "fullName", "Completion test")))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
        token = "Bearer " + registration.get("token").asText();
        user = registration.get("userId").asText();
    }

    @Test
    void difficultyAdviceIsIndependentOfPracticeAndHidesSavedOffersWhenDisabled() throws Exception {
        flags.findById("practice").orElseThrow().setEnabled(false);
        var attempt = easy("bubble", 1);
        assertEquals("medium", ok(post(BASE + "/" + attempt)).path("recommendedDifficulty").asText());
        assertEquals(1, ok(get(BASE + "/pending")).size());
        flags.findById("adaptive").orElseThrow().setEnabled(false);
        assertEquals(0, ok(get(BASE + "/pending")).size());
        mvc.perform(post(BASE + "/" + attempt).header("Authorization", token)).andExpect(status().isNotFound());
        mvc.perform(post(BASE + "/" + easy("bubble", 2)).header("Authorization", token)).andExpect(status().isNotFound());
        verify(gateway, times(1)).recommend(anyString(), anyList());
    }

    private JsonNode ok(MockHttpServletRequestBuilder req) throws Exception {
        return json.readTree(mvc.perform(req.header("Authorization",token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private String easy(String lesson, int seconds) throws Exception {
        return completed(lesson, "easy", seconds);
    }

    private String completed(String lesson, String difficulty, int seconds) throws Exception {
        String id = UUID.randomUUID().toString();
        Timestamp time = Timestamp.from(START.plusSeconds(seconds));
        jdbc.update("""
                insert into game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds,issued_at)
                values(?,?,?,?,'[2,1]',60,?)
                """, id,user,lesson,difficulty,time);
        String engine = lesson.equals("bubble") ? "bubble-v1" : "gameplay-v1";
        var meta=Map.of("mode","play","source","map","difficulty",difficulty,"engineVersion",engine);
        jdbc.update("""
                insert into learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,event_count)
                values(?,?,?, ?,?,'completed',3)
                """, user,id,lesson,json.writeValueAsString(meta),time);
        for (int seq=1;seq<=3;seq++) {
            var grade = seq==3 ? Map.of("attemptOutcome", Map.of("schemaVersion",1,"verified",true,
                    "status","completed","evidence","issued_completion_replay")) :
                    Map.of("firstResponse",seq==1,"serverVerified",true,"inputVerified",true,
                            "inputProvenance","server_challenge","correct",false);
            jdbc.update("""
                    insert into learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,
                        occurred_at,received_at,raw_event,evaluation) values(?,?,?,?,?,?,?,?,?)
                    """,user,id,seq,UUID.randomUUID().toString(),seq==3?"completed":lesson.equals("bubble")?"move":"action",
                    time,time,"{\"elapsedMs\":6000,\"details\":{\"activePlayMs\":3000}}",json.writeValueAsString(grade));
        }
        return id;
    }

    @Test
    void topicEntryRestoresAnIssuedEasyWithoutReceiptAndHonorsOldLogIdsAndGrades() throws Exception {
        String log = easy("selection", 4);
        String challenge = UUID.randomUUID().toString();
        jdbc.update("insert into game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds,issued_at) " +
                "select ?,user_id,lesson_id,difficulty,input_json,time_limit_seconds,issued_at from game_challenges where id=?", challenge, log);
        jdbc.update("update learning_attempts set metadata=jsonb_set(metadata::jsonb,'{serverChallengeId}',to_jsonb(?::text))::text where user_id=? and client_attempt_id=?", challenge, user, log);
        assertEquals("selection", ok(get("/api/game/me/state")).path("mapEasyPassedLessonIds").get(0).asText());
        assertEquals(0, jdbc.queryForObject("select count(*) from accepted_attempts where user_id=?", Integer.class,user));
        jdbc.update("update learning_interactions set evaluation='{}' where user_id=? and client_attempt_id=? and sequence_no=3",user,log);
        assertTrue(ok(get("/api/game/me/state")).path("mapEasyPassedLessonIds").isEmpty());
        jdbc.update("update learning_attempts set finalized_legacy_score='{\"stars\":2}' where user_id=? and client_attempt_id=?",user,log);
        assertEquals("selection", ok(get("/api/game/me/state")).path("mapEasyPassedLessonIds").get(0).asText());
        jdbc.update("update learning_interactions set evaluation='{\"attemptOutcome\":{\"verified\":false}}' where user_id=? and client_attempt_id=? and sequence_no=3",user,log);
        assertTrue(ok(get("/api/game/me/state")).path("mapEasyPassedLessonIds").isEmpty());
        jdbc.update("update learning_interactions set evaluation='{}' where user_id=? and client_attempt_id=? and sequence_no=3",user,log);
        jdbc.update("update learning_attempts set metadata=(metadata::jsonb || '{\"source\":\"classroom\"}')::text where user_id=? and client_attempt_id=?",user,log);
        assertTrue(ok(get("/api/game/me/state")).path("mapEasyPassedLessonIds").isEmpty());
    }

    @Test
    void predictionUsesConfirmedHistoryAndDerivesOnePendingItemPerLesson() throws Exception {
        String older=easy("selection",2), latest=easy("selection",4), other=easy("bubble",6);
        var selection = new CompletionGateway.Observation("selection","easy",true,2,0,1,.05);
        when(gateway.recommend("selection",List.of(selection))).thenReturn(new CompletionGateway.Decision("fixture",.92,.71,"hard"));
        var oldAdvice=ok(post(BASE+"/"+older));
        assertEquals("ai",oldAdvice.get("source").asText());
        assertEquals(.92,oldAdvice.get("mediumProbability").asDouble());
        assertEquals(.71,oldAdvice.get("hardProbability").asDouble());
        assertEquals("hard",oldAdvice.get("recommendedDifficulty").asText());
        assertEquals(oldAdvice,ok(post(BASE+"/"+older)));
        verify(gateway,times(1)).recommend("selection",List.of(selection));
        var latestAdvice=ok(post(BASE+"/"+latest));
        assertEquals("rules",latestAdvice.get("source").asText());
        assertFalse(latestAdvice.hasNonNull("hardProbability"));
        assertEquals("medium",latestAdvice.get("recommendedDifficulty").asText());
        String otherId=ok(post(BASE+"/"+other)).get("id").asText();
        var pending=ok(get(BASE+"/pending"));
        assertEquals(2,pending.size());
        assertEquals(otherId,pending.get(0).get("id").asText());
        assertEquals(latestAdvice,pending.get(1));

        var issued=json.readTree(mvc.perform(post("/api/game/me/sort-challenges").param("lessonId","selection")
                .param("difficulty","medium").header("Authorization",token)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray());
        String challenge=issued.get("clientAttemptId").asText();
        String played=UUID.randomUUID().toString();
        var req=json.createObjectNode().put("schemaVersion",1).put("engineVersion","gameplay-v1").put("lessonId","selection")
                .put("difficulty","medium").put("stage",1).put("mode","play").put("source","map")
                .put("serverChallengeId",challenge).put("difficultyRecommendationId",latestAdvice.get("id").asText())
                .put("startedAt",Instant.now().toString());
        req.putArray("events").addObject().put("eventId",UUID.randomUUID().toString()).put("sequence",1)
                .put("kind","started").put("elapsedMs",0).put("occurredAt",Instant.now().toString());
        String upload="/api/game/me/learning-attempts/"+played+"?format=gameplay-v1";
        ok(put(upload).contentType("application/json").content(req.toString()));
        ok(put(upload).contentType("application/json").content(req.toString()));
        assertEquals("explicit",jdbc.queryForObject("select context_json::jsonb->>'choiceSource' from adaptive_recommendations where id=?",
                String.class,latestAdvice.get("id").asText()));
        assertEquals(latestAdvice.get("id").asText(),jdbc.queryForObject("""
                select metadata::jsonb->>'difficultyRecommendationId' from learning_attempts
                where user_id=? and client_attempt_id=?
                """,String.class,user,played));
        var remaining=ok(get(BASE+"/pending"));
        assertEquals(1,remaining.size());
        assertEquals(otherId,remaining.get(0).get("id").asText());
        String stale = UUID.randomUUID().toString();
        ok(put("/api/game/me/learning-attempts/"+stale+"?format=gameplay-v1").contentType("application/json").content(req.toString()));
        ok(put("/api/game/me/learning-attempts/"+stale+"?format=gameplay-v1").contentType("application/json").content(req.toString()));
        assertNull(jdbc.queryForObject("select metadata::jsonb->>'difficultyRecommendationId' from learning_attempts where user_id=? and client_attempt_id=?",
                String.class,user,stale));

        completed("selection", "medium", 7);
        String manualId=ok(post(BASE+"/"+easy("selection",8))).get("id").asText();
        var hard=json.readTree(mvc.perform(post("/api/game/me/sort-challenges").param("lessonId","selection")
                .param("difficulty","hard").header("Authorization",token)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray());
        req.remove("difficultyRecommendationId");
        req.put("difficulty","hard").put("serverChallengeId",hard.get("clientAttemptId").asText());
        ok(put("/api/game/me/learning-attempts/"+UUID.randomUUID()+"?format=gameplay-v1")
                .contentType("application/json").content(req.toString()));
        var context=json.readTree(jdbc.queryForObject("select context_json from adaptive_recommendations where id=?",String.class,manualId));
        assertEquals("manual",context.get("choiceSource").asText());
        assertEquals("hard",context.get("playedDifficulty").asText());
        assertFalse(context.get("followedRecommendation").asBoolean());
        assertEquals(1,ok(get(BASE+"/pending")).size());
    }

    @Test
    void requiresLearnerAndVerifiedSelectableMapEasy() throws Exception {
        mvc.perform(get(BASE+"/pending")).andExpect(status().isUnauthorized());
        var teacher=json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email","instructor@algoventure.edu","password","Instructor@Test123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        mvc.perform(get(BASE+"/pending").header("Authorization","Bearer "+teacher.get("token").asText()))
                .andExpect(status().isForbidden());
        String id=easy("bubble",1);
        jdbc.update("update learning_interactions set evaluation='{}' where user_id=? and client_attempt_id=? and sequence_no=3",user,id);
        jdbc.update("update learning_attempts set finalized_legacy_score='{\"stars\":0}' where user_id=? and client_attempt_id=?",user,id);
        mvc.perform(post(BASE+"/"+id).header("Authorization",token)).andExpect(status().isNotFound());
        verifyNoInteractions(gateway);
    }

    @Test
    void allSelectableLessonsCanRetainSeparatePendingOffers() throws Exception {
        var lessons = List.of("bubble","selection","insertion","merge","quick","linear","binary",
                "stack-mixed","queue-mixed","graph-basics","bfs","dfs","dijkstra");
        for (int i=0;i<lessons.size();i++) {
            String lesson = lessons.get(i);
            var offer = ok(post(BASE+"/"+easy(lesson,i)));
            assertEquals(lesson,offer.get("lessonId").asText());
            assertEquals("rules",offer.get("source").asText());
            assertEquals("attempt_pass",offer.get("predictionTarget").asText());
            assertEquals(.70,offer.get("targetCorrectness").asDouble());
        }
        assertEquals(lessons.size(),ok(get(BASE+"/pending")).size());
        var original = ok(get(BASE+"/latest").param("lessonId","bubble"));
        assertEquals("bubble",original.get("lessonId").asText());
        mvc.perform(post(BASE+"/"+easy("matrix",15)).header("Authorization",token)).andExpect(status().isNotFound());
        registerLearner();
        assertEquals(0,ok(get(BASE+"/pending")).size());
        mvc.perform(post(BASE+"/"+original.get("attemptId").asText()).header("Authorization",token)).andExpect(status().isNotFound());
    }
}
