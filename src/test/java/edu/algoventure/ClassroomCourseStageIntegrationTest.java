package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class ClassroomCourseStageIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;

    private MockHttpSession teacher;
    private String token, classroom, user;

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

    @BeforeEach void enroll() throws Exception {
        teacher = (MockHttpSession) mvc.perform(body(post("/api/auth/login").with(csrf()),
                Map.of("email","instructor@algoventure.edu", "password","Instructor@Test123")))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        classroom = instruct(body(post("/api/instructor/classes"), Map.of("name", "Stages " + UUID.randomUUID(),
                "description", "", "level", "basic"))).path("id").asText();
        var learner = read(body(post("/api/game/auth/register"), Map.of("email", UUID.randomUUID() + "@example.test",
                "password", "Learner@Test123", "fullName", "Test learner")));
        token = "Bearer " + learner.path("token").asText();
        user = learner.path("userId").asText();
        learn(body(post("/api/learner/classes/join"), Map.of("code", issueJoinCode(mvc, json, teacher, classroom))));
    }

    private String assign(String lesson, boolean first) throws Exception {
        var hard = Map.of("stage", 3, "timeLimitSeconds", 120);
        var stages = first ? List.of(Map.of("stage", 1, "timeLimitSeconds", 75), hard) : List.of(hard);
        String id = instruct(body(post("/api/instructor/assignments"), Map.of("classId", classroom,
                "title", "Stages " + lesson, "description", "", "status", "Active", "due", "2099-02-01",
                "lessonIds", List.of(lesson), "lessonConfigs", Map.of(lesson, Map.of("stages", stages))))).path("id").asText();
        em.flush();
        em.clear();
        return id;
    }

    private MockHttpServletRequestBuilder issue(String id, String lesson, int stage, String key) {
        String endpoint = switch (lesson) {
            case "matrix" -> "matrix";
            case "tree-basics", "bst-search" -> "tree-work";
            default -> "tree-traversal";
        };
        return post("/api/game/me/" + endpoint + "-challenges")
                .param("assignmentId", id).param("client", "unity").param("lessonId", lesson)
                .param("includeNodes", "true").param("randomRules", "true").param("treeActionVersion", "1")
                .param("clientRequestId", key).header("X-Classroom-Stage", stage).header("X-Classroom-Device", "integration-device");
    }

    @Test void matrixSubsetUnlocksOnlyAssignedSuccessorAndNeverReusesAnotherStagesKey() throws Exception {
        String id = assign("matrix", true), key = UUID.randomUUID().toString();
        mvc.perform(issue(id, "matrix", 3, UUID.randomUUID().toString()).header("Authorization", token))
                .andExpect(status().is4xxClientError());
        complete(id, "matrix", 1, key);
        mvc.perform(issue(id, "matrix", 3, key).header("Authorization", token)).andExpect(status().is4xxClientError());
        complete(id, "matrix", 3, UUID.randomUUID().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"matrix", "tree-basics", "bst-search", "tree-bfs", "tree-dfs"})
    void hardOnlyScoresOneAssignedStage(String lesson) throws Exception {
        complete(assign(lesson, false), lesson, 3, UUID.randomUUID().toString());
    }

    private void complete(String id, String lesson, int stage, String key) throws Exception {
        var issued = learn(issue(id, lesson, stage, key));
        var attempt = issued.path("clientAttemptId").asText();
        assertEquals(stage, issued.path("classroomStage").asInt());
        assertEquals(stage == 1 ? 75 : 120, issued.path("timeLimitSeconds").asInt());
        assertFalse(issued.hasNonNull("stageTimeLimits"));
        boolean matrix = lesson.equals("matrix");
        var rounds = issued.path(matrix ? "boards" : "rounds");
        assertEquals(1, rounds.size());
        var board = rounds.get(0);
        var actions = new ArrayList<GameplayActionRequest>();
        var proof = new ArrayList<GameplayActionRequest>();
        var round = new GameplayActionRequest("round", stage - 1);
        Object snapshot;
        if (matrix) {
            assertEquals(stage, board.path("stage").asInt());
            proof.add(round);
            if (stage == 1) board.path("targets").forEach(cell -> actions.add(new GameplayActionRequest("select", cell.asInt())));
            else for (int i = 0; i < 9; i++) actions.add(new GameplayActionRequest("select", i));
            proof.addAll(actions);
            snapshot = board;
        } else if (lesson.equals("tree-basics") || lesson.equals("bst-search")) {
            var nodes = board.path("nodes");
            actions.add(round);
            if (lesson.equals("tree-basics")) {
                nodes.fields().forEachRemaining(pair -> actions.add(new GameplayActionRequest("node",
                        Integer.parseInt(pair.getKey()), pair.getValue().asInt())));
            } else for (var task : board.path("tasks")) {
                int slot = 0;
                while (nodes.has(String.valueOf(slot))) {
                    int value = nodes.get(String.valueOf(slot)).asInt();
                    actions.add(new GameplayActionRequest("visit", slot));
                    if (value == task.asInt()) break;
                    slot = 2 * slot + (task.asInt() < value ? 1 : 2);
                }
            }
            proof.addAll(actions);
            snapshot = Map.of("roundIndex", stage - 1, "rounds", rounds);
        } else {
            var deck = json.readValue(jdbc.queryForObject("select input_json from game_challenges where id=?",
                    String.class, attempt), TreeTraversalTrace.Board.class);
            actions.addAll(TreeTraversalTrace.roundActions(deck, stage - 1));
            actions.stream().filter(a -> a.action().equals("visit")).forEach(proof::add);
            snapshot = Map.of("roundIndex", stage - 1, "rounds", rounds, "nodes", board.path("nodes"),
                    "sizes", deck.sizes(), "breadthFirst", deck.breadthFirst(), "flexibleWithinLevel", false);
        }
        var events = new ArrayList<Map<String, Object>>();
        events.add(event(1, "started", Map.of("inputSnapshot", snapshot)));
        for (var action : actions) {
            var fields = new HashMap<String, Object>(Map.of("action", action.action(), "index", action.index(),
                    "clientOutcome", "accepted"));
            if (action.target() != null) fields.put("target", action.target());
            events.add(event(events.size() + 1, "action", fields));
        }
        events.add(event(events.size() + 1, "completed", Map.of("details", Map.of("activePlayMs", 0), "clientTimeScore", 1000)));
        var payload = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
                Map.entry("timingRulesVersion", 1), Map.entry("lessonId", lesson), Map.entry("mode", "play"),
                Map.entry("source", "classroom"), Map.entry("assignmentId", id), Map.entry("difficulty", matrix ? "easy" : "hard"),
                Map.entry("stage", stage), Map.entry("serverChallengeId", attempt),
                Map.entry("startedAt", events.getFirst().get("occurredAt")), Map.entry("inputSnapshot", snapshot), Map.entry("events", events));
        var partial = new HashMap<String, Object>(payload);
        partial.put("events", events.subList(0, 3));
        learn(body(put("/api/game/me/learning-attempts/" + attempt).param("format", "gameplay-v1")
                .header("X-Classroom-Device", "integration-device"), partial));
        em.flush();
        em.clear();
        var resumed = learn(issue(id, lesson, stage, key));
        assertEquals(attempt, resumed.path("clientAttemptId").asText());
        assertEquals(stage, resumed.path("classroomStage").asInt());
        assertEquals(rounds, resumed.path(matrix ? "boards" : "rounds"));
        learn(body(put("/api/game/me/learning-attempts/" + attempt).param("format", "gameplay-v1")
                .header("X-Classroom-Device", "integration-device"), payload));
        em.flush();
        assertEquals(List.of(stage), jdbc.queryForList("select stage from game_stage_scores where user_id=? and client_attempt_id=? and terminal and not ranked", Integer.class, user, attempt));
        var completion = new CompleteLessonRequest(UUID.fromString(attempt), lesson, stage, id, proof);
        learn(body(post("/api/game/me/completions").header("X-Classroom-Device", "integration-device"), completion));
        em.flush();
        em.clear();
        assertEquals(List.of(stage), jdbc.queryForList("select stage from accepted_attempts where client_attempt_id=? and assignment_id=?", Integer.class, attempt, id));
    }

    private Map<String, Object> event(int sequence, String kind, Map<String, Object> fields) {
        var event = new HashMap<String, Object>(Map.of("sequence", sequence, "eventId", UUID.randomUUID(),
                "kind", kind, "elapsedMs", sequence, "occurredAt", Instant.parse("2026-11-16T00:00:00Z")));
        event.putAll(fields);
        return event;
    }
}
