package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.service.QuizExpiryJob;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class QuizSessionsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired QuizExpiryJob expiry;
    @Autowired jakarta.persistence.EntityManager em;

    private MockHttpSession teacher;
    private String token, classroom, user, quiz, path;

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType("application/json").content(json.writeValueAsString(value));
    }

    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode learn(MockHttpServletRequestBuilder request) throws Exception {
        return read(request.header("Authorization", token));
    }

    private JsonNode instruct(MockHttpServletRequestBuilder request) throws Exception {
        return read(request.session(teacher).with(csrf()));
    }

    private JsonNode start(String device) throws Exception {
        return learn(body(post(path + "/start"), Map.of("deviceId", device)));
    }

    private Map<String, Object> answers(JsonNode session, int revision, String... selected) {
        return Map.of("deviceId", "first", "clientAttemptId", session.path("clientAttemptId").asText(),
                "revision", revision, "answers", List.of(Map.of("questionId", "multi", "selectedOptionIds", List.of(selected))));
    }

    @BeforeEach void deliver() throws Exception {
        teacher = (MockHttpSession) mvc.perform(body(post("/api/auth/login").with(csrf()),
                Map.of("email","instructor@algoventure.edu", "password","Instructor@Test123")))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        classroom = instruct(body(post("/api/instructor/classes"), Map.of("name", "Quiz " + UUID.randomUUID(),
                "description", "", "level", "basic"))).path("id").asText();
        var learner = read(body(post("/api/game/auth/register"), Map.of("email", UUID.randomUUID() + "@example.test",
                "password", "Learner@Test123", "fullName", "Test learner")));
        token = "Bearer " + learner.path("token").asText();
        user = learner.path("userId").asText();
        learn(body(post("/api/learner/classes/join"), Map.of("code", issueJoinCode(mvc, json, teacher, classroom))));
        var options = List.of(Map.of("id","a","text","A"), Map.of("id","b","text","B"), Map.of("id","c","text","C"));
        var multi = Map.of("id","multi","prompt","Choose two","options",options,"correctOptionIds",List.of("a","c"),
                "points",2,"explanation","Hidden text");
        var single = Map.of("id","single","prompt","Choose one","options",options,"correctOptionId","b","points",1);
        var published = instruct(body(post("/api/instructor/quizzes"), Map.of("classId", classroom, "title", "Quiz",
                "description", "", "status", "Published", "due", "2099-01-01", "durationMinutes", 10,
                "questions", List.of(multi,single), "recipientUserIds", List.of(user))));
        assertEquals(10, published.path("durationMinutes").asInt());
        quiz = published.path("id").asText();
        path = "/api/learner/assignments/" + quiz;
    }

    @Test void activePaperIsPrivateDeviceSwitchGradesLatestConfirmedSnapshotOnce() throws Exception {
        var intro = learn(get(path));
        assertEquals(2, intro.path("questionCount").asInt());
        assertTrue(intro.path("questions").isEmpty());
        var first = start("first");
        assertEquals(600, Instant.parse(first.path("expiresAt").asText()).getEpochSecond()
                - Instant.parse(first.path("startedAt").asText()).getEpochSecond());
        assertFalse(first.toString().contains("correctOptionIds"));
        assertFalse(first.toString().contains("Hidden text"));
        var draft = answers(first, 2, "c", "a");
        learn(body(put(path + "/draft"), draft));
        learn(body(put(path + "/draft"), answers(first, 1, "a")));
        var resumed = start("first");
        assertEquals(first.path("questions"), resumed.path("questions"));
        assertEquals(resumed.path("questions").findValuesAsText("id"), resumed.path("answers").findValuesAsText("questionId"));
        assertTrue(resumed.path("answers").findValues("selectedIndex").stream().allMatch(JsonNode::isNull));
        assertEquals(2, resumed.path("revision").asInt());
        assertTrue(learn(get(path + "/attempts")).isEmpty());
        var switched = start("second");
        var receipt = switched.path("submission");
        assertTrue(switched.path("questions").isEmpty());
        assertEquals("DEVICE_CHANGED", receipt.path("reason").asText());
        assertEquals(66.67, receipt.path("score").asDouble());
        assertTrue(receipt.path("answers").isEmpty());
        assertEquals(receipt, learn(body(post(path + "/attempts"), draft)));
        assertEquals(1, learn(get(path + "/attempts")).size());
        var stats = instruct(get("/api/instructor/classes/" + classroom + "/quizzes/" + quiz + "/results/questions"));
        assertEquals(1, stats.path("automaticSubmissions").asInt());
        assertEquals(1, stats.at("/questions/0/correct").asInt());
        assertEquals(1, stats.at("/questions/0/options/0/selected").asInt());
        assertEquals(0, stats.at("/questions/0/options/1/selected").asInt());
        assertEquals(1, stats.at("/questions/0/options/2/selected").asInt());
        assertEquals(1, stats.at("/questions/1/blank").asInt());
    }

    @Test void closeAloneDoesNotPublishAnswersAndWithdrawalAlsoRedactsSavedReceipts() throws Exception {
        var started = start("first");
        var payload = new LinkedHashMap<>(answers(started, 1, "a","c"));
        payload.put("abandon", true);
        var receipt = learn(body(post(path + "/attempts"), payload));
        assertEquals("ABANDONED", receipt.path("reason").asText());
        assertTrue(receipt.path("answers").isEmpty());
        String release = "/api/instructor/quizzes/" + quiz + "/answers";
        mvc.perform(body(post("/api/instructor/assignments/" + quiz + "/close"), Map.of("reason", "All done"))
                .session(teacher).with(csrf())).andExpect(status().isNoContent());
        em.flush();
        em.clear();
        assertTrue(learn(get(path)).path("questions").isEmpty());
        instruct(body(put(release), Map.of("published",true)));
        var reviewed = learn(get(path)).path("questions");
        assertEquals(started.at("/questions/0/optionIds"), reviewed.get(0).path("optionIds"));
        assertTrue(reviewed.toString().contains("Hidden text"));
        assertEquals(2, learn(get(path + "/attempts")).at("/0/answers/0/selectedOptionIds").size());
        instruct(body(put(release), Map.of("published",false)));
        assertTrue(learn(get(path)).path("questions").isEmpty());
        assertTrue(learn(get(path + "/attempts")).at("/0/answers").isEmpty());
        assertEquals(receipt, learn(body(post(path + "/attempts"), payload)));
    }

    @Test void resumeKeepsLastSaveAndBothViewsRespectTimeoutBeforeTheSweep() throws Exception {
        var session = start("first");
        assertFalse(session.hasNonNull("savedAt"));
        var saved = learn(body(put(path + "/draft"), answers(session, 1, "a","c")));
        assertTrue(saved.hasNonNull("savedAt"));
        assertEquals(saved.get("savedAt"), start("first").get("savedAt"));
        jdbc.update("update quiz_sessions set started_at=clock_timestamp()-interval '11 minutes' where quiz_id=?", quiz);
        var item = learn(get(path));
        assertTrue(item.path("completed").asBoolean());
        assertFalse(item.path("canPlay").asBoolean(true));
        assertFalse(item.path("quizStarted").asBoolean(true));
        assertEquals("TIMEOUT", item.path("reason").asText());
        assertEquals(200.0/3, item.path("score").asDouble(), .001);
        var grade = instruct(get("/api/instructor/classes/" + classroom + "/gradebook")).at("/students/0/results/0");
        assertEquals(item.get("score"), grade.get("score"));
        assertEquals(0, jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
        expiry.expire();
        var late = learn(body(post(path+"/attempts"),answers(session, 2)));
        assertEquals("TIMEOUT", late.path("reason").asText());
        assertEquals(66.67, late.path("score").asDouble());
        assertEquals(1, jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
    }

    @Test void expiryPersistsBlankAfterDeselectionEvenWithoutClient() throws Exception {
        var session = start("first");
        learn(body(put(path + "/draft"), answers(session, 1, "c", "a")));
        learn(body(put(path + "/draft"), answers(session, 2)));
        jdbc.update("""
            UPDATE quiz_sessions SET started_at=clock_timestamp()-interval '11 minutes',
                   next_check_at=clock_timestamp()-interval '1 minute' WHERE quiz_id=?
            """, quiz);
        expiry.expire();
        expiry.expire();
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM quiz_attempts WHERE quiz_id=?", Integer.class, quiz));
        var submission = learn(get(path + "/attempts")).get(0);
        assertEquals("TIMEOUT", submission.path("reason").asText());
        assertEquals(0, submission.path("score").asDouble(-1));
    }

    @Test void lateSubmissionCannotOverwriteTheLatestOnTimeDraft() throws Exception {
        var session = start("first");
        learn(body(put(path + "/draft"), answers(session, 1, "a", "c")));
        jdbc.update("update quizzes set due=current_date-1,due_time=null where id=?", quiz);
        em.clear();
        var late = learn(body(post(path + "/attempts"), answers(session, 2, "a")));
        assertEquals("DEADLINE", late.path("reason").asText());
        assertEquals(66.67, late.path("score").asDouble());
        assertEquals(late, learn(get(path + "/attempts")).get(0));
    }

    @Test void historicalRowsWithoutAnswerEvidenceKeepTheStoredGradeAndIdentity() throws Exception {
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into quiz_attempts(id,user_id,quiz_id,client_id,result,score) values(?,?,?,?,'{}',87)",
                id, user, quiz, UUID.randomUUID().toString());
        var receipt = learn(get(path + "/attempts")).get(0);
        assertEquals(id, receipt.path("id").asText());
        assertEquals(quiz, receipt.path("assignmentId").asText());
        assertEquals(87, receipt.path("scorePercent").asInt());
        assertEquals(87.0, receipt.path("score").asDouble());
        assertTrue(receipt.path("answers").isEmpty());
    }
}
