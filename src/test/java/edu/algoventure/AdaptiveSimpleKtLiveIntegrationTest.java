package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.PracticeCatalogService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Opt-in real HTTP inference; all learner fixtures use the isolated test database and roll back. */
@EnabledIfEnvironmentVariable(named = "AI_INTEGRATION_URL", matches = "http://127\\.0\\.0\\.1:[0-9]+")
@Import(PersistenceFixture.class)
@SpringBootTest(properties = {
        "app.ai.expected-model-architecture=simplekt",
        "app.ai.bubble-feature-model-enabled=false",
        "app.ai.bubble-history-scope=minigame",
        "app.ai.allow-test-artifacts=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdaptiveSimpleKtLiveIntegrationTest {
    @Autowired PersistenceFixture fixtures;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AdaptiveGateway gateway;
    @Autowired PracticeCatalogService catalog;
    @Autowired ClassroomService classrooms;
    @Autowired AssignmentService assignments;

    @DynamicPropertySource
    static void aiAddress(DynamicPropertyRegistry properties) {
        properties.add("app.ai.url", () -> System.getenv("AI_INTEGRATION_URL"));
    }

    @Test
    void serverGradedHistoryReachesRealSimpleKtAndRecommendationIsClosestToPointSeven() throws Exception {
        fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id IN ('practice','adaptive')");
        String email = "qa.simplekt-live." + UUID.randomUUID() + "@example.test";
        JsonNode account = json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "password", "Fixture@12345", "fullName", "AI integration fixture"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String token = "Bearer " + account.path("token").asText();

        // Use a catalog board covered by this pilot's finite question vocabulary.
        var input = catalog.all().getFirst().getInput();
        var trace = new BubbleTrace(input);
        var before = trace.snapshot();
        var event = new LinkedHashMap<String, Object>(Map.of("eventId", UUID.randomUUID(), "sequence", 1,
                "kind", "move", "elapsedMs", 100, "occurredAt", "2026-11-02T00:00:01Z", "itemId", 2,
                "targetIndex", 1, "inputMethod", "keyboard", "before", before));
        // This is an incorrect first response; Backend, rather than the fixture, assigns its label.
        var upload = new LinkedHashMap<>(Map.of("schemaVersion", 1, "engineVersion", "bubble-v1", "lessonId", "bubble",
                "mode", "play", "source", "map", "difficulty", "easy", "input", input,
                "startedAt", "2026-11-02T00:00:00Z", "events", List.of(event)));
        mvc.perform(put("/api/game/me/learning-attempts/" + UUID.randomUUID()).header("Authorization", token)
                        .contentType("application/json").content(json.writeValueAsString(upload)))
                .andExpect(status().isOk());

        UUID requestId = UUID.randomUUID();
        JsonNode recommendation = recommend(token, requestId);
        assertEquals("ready", recommendation.path("status").asText(), recommendation.toString());
        assertEquals("target-correctness-v1:0.70", recommendation.path("policyVersion").asText());
        assertEquals("first_swap_opportunity", recommendation.path("predictionTarget").asText());
        assertEquals("experimental_target_correctness", recommendation.path("reasonCode").asText());
        assertEquals(1, recommendation.path("historyUsed").asInt());
        assertEquals(0, recommendation.path("historySkipped").asInt());
        assertFalse(recommendation.path("testOnly").asBoolean());

        var canonicalBefore = Map.<String, Object>of("items", before.getItems().stream().map(item -> Map.of("value", item.getValue())).toList(),
                "pair", before.getPair(), "end", before.getEnd(), "pass", before.getPass());
        var history = List.of(new AdaptiveGateway.Observation(PracticeCatalogService.questionId(before),
                BubbleTrace.KNOWLEDGE_COMPONENT, 0, canonicalBefore));
        var scores = new ArrayList<AdaptiveGateway.Result>();
        for (var exercise : catalog.all()) {
            var board = new BubbleTrace(exercise.getInput()).snapshot();
            var candidate = new AdaptiveGateway.Candidate(exercise.getId(), exercise.getQuestionId(), exercise.getKcId(),
                    Map.of("items", board.getItems().stream().map(item -> Map.of("value", item.getValue())).toList(),
                            "pair", board.getPair(), "end", board.getEnd(), "pass", board.getPass()));
            var request = new AdaptiveGateway.Request(1, "first_swap_opportunity", "bubble-board-v1", history,
                    List.of(candidate), "bubble");
            request.setHistoryScope("minigame");
            var score = gateway.recommend(request);
            assertEquals("ready", score.getStatus(), score.getReasonCode());
            assertEquals("simplekt", score.getModelArchitecture());
            assertEquals(recommendation.path("modelVersion").asText(), score.getModelVersion());
            scores.add(score);
        }
        var expected = scores.stream().min(Comparator
                .comparingDouble((AdaptiveGateway.Result score) -> Math.abs(score.getPredictedCorrectness() - .70))
                .thenComparing(AdaptiveGateway.Result::getExerciseId)).orElseThrow();
        assertEquals(expected.getExerciseId(), recommendation.path("exerciseId").asText());
        assertEquals(expected.getPredictedCorrectness(), recommendation.path("predictedCorrectness").asDouble(), 1e-7);
        assertEquals(recommendation, recommend(token, requestId));

        var state = json.readTree(mvc.perform(get("/api/game/me/knowledge-state").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals("ready", state.path("modelStatus").asText(), state.toString());
        assertEquals("simplekt", state.path("modelArchitecture").asText());
        assertEquals(3, state.path("candidatePredictions").size());
        assertEquals(0., state.path("knowledgeComponents").get(0).path("observedCorrectnessRate").asDouble());
        assertTrue(state.path("knowledgeComponents").get(0).path("predictedCorrectnessMean").asDouble() >= 0);
    }

    private JsonNode recommend(String token, UUID requestId) throws Exception {
        return json.readTree(mvc.perform(post("/api/game/me/practice/recommendations").header("Authorization", token)
                        .contentType("application/json").content(json.writeValueAsString(Map.of("clientRequestId", requestId))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void gradedChallengeOffersPersonalBubbleReplayWithoutTouchingTheOfficialResult() throws Exception {
        fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id IN ('practice','adaptive')");
        var learner = registerLearner();
        String token = "Bearer " + learner.path("token").asText();
        String userId = learner.path("userId").asText();
        var stranger = registerLearner();
        String teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
        var classroom = classrooms.save(teacher, null, new SaveClassroomRequest("Challenge feedback test", "", ClassroomLevel.BASIC));
        fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom.getId(), userId);
        var input = catalog.get("bubble-5-v2").getInput();
        var config = new AssignmentLessonConfigRequest(60, GameDifficulty.MEDIUM, input);
        config.setSortOrder("ascending");
        String assignment = assignments.save(teacher, null, new SaveAssignmentRequest(classroom.getId(), "Bubble feedback",
                "", AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"), Map.of("bubble", config))).getId();
        String path = "/api/learner/assignments/" + assignment + "/challenge-feedback";
        mvc.perform(get(path).header("Authorization", "Bearer " + stranger.path("token").asText())).andExpect(status().isNotFound());
        mvc.perform(post(path + "/bubble-replay").header("Authorization", token)).andExpect(status().isNoContent());
        var issued = json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId", assignment)
                        .header("Authorization", token)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String attempt = issued.path("clientAttemptId").asText();
        uploadBubble(token, attempt, input, "medium", assignment, null, null, true);
        fixtures.scalar("SELECT 1", Integer.class); // Flush the test transaction before the JDBC readback.
        var feedback = readFeedback(token, path);
        assertEquals(0, feedback.path("completedLessons").asInt());
        assertEquals(1, feedback.path("totalLessons").asInt());
        assertEquals("medium", feedback.path("lessons").get(0).path("difficulty").asText());
        assertEquals(1, feedback.path("lessons").get(0).path("incorrectFirstResponses").asInt());

        var completion = Map.of("clientAttemptId", attempt, "lessonId", "bubble", "stage", 1, "assignmentId", assignment);
        mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
                .content(json.writeValueAsString(completion))).andExpect(status().isOk());
        fixtures.scalar("SELECT 1", Integer.class);
        feedback = readFeedback(token, path);
        assertEquals(1, feedback.path("completedLessons").asInt());
        assertEquals("bubble", feedback.path("completedLessonIds").get(0).asText());
        var replay = json.readTree(mvc.perform(post(path + "/bubble-replay").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals("simplekt", replay.path("modelArchitecture").asText());
        assertEquals("target-correctness-v1:0.70", replay.path("policyVersion").asText());
        assertNotEquals("hard", replay.path("difficulty").asText());
        String recommendation = replay.path("recommendationId").asText();
        assertEquals(replay, json.readTree(mvc.perform(post(path + "/bubble-replay").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()));
        String exercise = replay.path("exerciseId").asText();
        assertEquals(json.valueToTree(catalog.get(exercise).getInput()), replay.path("input"));

        String replayAttempt = UUID.randomUUID().toString();
        uploadBubble(token, replayAttempt, catalog.get(exercise).getInput(), replay.path("difficulty").asText(),
                null, exercise, recommendation, false);
        assertEquals("completed", fixtures.scalar("SELECT status FROM learning_attempts WHERE client_attempt_id=?",
                String.class, replayAttempt));
        assertEquals(1, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND assignment_id=?",
                Integer.class, userId, assignment));
        assertEquals(feedback, readFeedback(token, path));
    }

    private JsonNode registerLearner() throws Exception {
        return json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", UUID.randomUUID() + "@example.test",
                        "password", "Fixture@12345", "fullName", "Challenge feedback fixture"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode readFeedback(String token, String path) throws Exception {
        return json.readTree(mvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void uploadBubble(String token, String id, List<Integer> input, String difficulty,
                              String assignment, String exercise, String recommendation, boolean makeMistake) throws Exception {
        var trace = new BubbleTrace(input, "ascending");
        var started = Instant.now().minusSeconds(2);
        var events = new ArrayList<Map<String, Object>>();
        if (makeMistake) addMove(trace, events, started, 2, 1);
        while (!trace.done()) addMove(trace, events, started, trace.items().get(trace.pair()).getId(), trace.pair() + 1);
        events.add(Map.of("eventId", UUID.randomUUID(), "sequence", events.size() + 1, "kind", "completed",
                "elapsedMs", 1500, "occurredAt", started.plusMillis(1500)));
        var upload = new LinkedHashMap<String, Object>(Map.of("schemaVersion", 1, "engineVersion", "bubble-v1", "lessonId", "bubble",
                "mode", "play", "source", assignment == null ? "map" : "classroom", "difficulty", difficulty, "input", input,
                "startedAt", started, "sortOrder", "ascending", "events", events));
        if (assignment != null) upload.put("assignmentId", assignment);
        if (exercise != null) {
            upload.put("activity", "supplementary");
            upload.put("exerciseId", exercise);
            upload.put("recommendationId", recommendation);
        }
        mvc.perform(put("/api/game/me/learning-attempts/" + id).header("Authorization", token)
                .contentType("application/json").content(json.writeValueAsString(upload)))
                .andExpect(status().isOk());
    }

    private void addMove(BubbleTrace trace, List<Map<String,Object>> events, Instant started, int item, int target) {
        int sequence = events.size() + 1;
        int elapsed = 50 * sequence;
        events.add(Map.of("eventId", UUID.randomUUID(), "sequence", sequence, "kind", "move",
                "elapsedMs", elapsed, "occurredAt", started.plusMillis(elapsed), "inputMethod", "keyboard",
                "itemId", item, "targetIndex", target, "before", trace.snapshot()));
        trace.move(item, target);
    }
}
