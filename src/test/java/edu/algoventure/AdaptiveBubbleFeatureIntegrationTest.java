package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.service.AccountService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Uses only the dedicated test-profile database; every fixture rolls back. */
@Import(PersistenceFixture.class)
@SpringBootTest(properties = "app.ai.bubble-feature-model-enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdaptiveBubbleFeatureIntegrationTest extends AdaptiveBubbleContractFixture {
    @Test
    void featureHistoryContainsOnlyEligibleMinigameFirstResponsesInArrivalOrder() throws Exception {
        var learner = register();
        String older = "00000000-0000-0000-0000-000000000001";
        String later = "00000000-0000-0000-0000-000000000002";
        String tiedLater = "00000000-0000-0000-0000-000000000003";
        // Deliberately insert out of arrival/attempt/sequence order.
        insertAttempt(learner.id(), tiedLater, metadata("minigame", "classroom"), "2026-11-02T00:00:00Z");
        insertEvent(learner.id(), tiedLater, 1, evaluation(List.of(4, 2, 3, 1), false, true));
        insertAttempt(learner.id(), later, metadata("minigame", "map"), "2026-11-02T00:00:00Z");
        insertEvent(learner.id(), later, 3, evaluation(List.of(3, 2, 1), true, true));
        insertEvent(learner.id(), later, 1, evaluation(List.of(2, 1, 3), false, true));
        insertAttempt(learner.id(), older, metadata(null, "map"), "2026-11-01T00:00:00Z");
        insertEvent(learner.id(), older, 1, evaluation(List.of(3, 1, 2), true, null));
        String legacyNull = UUID.randomUUID().toString();
        insertAttempt(learner.id(), legacyNull, metadata("minigame", "map"), "2026-10-31T00:00:00Z");
        var nullVerification = evaluation(List.of(6, 2, 5, 3), false, null);
        nullVerification.put("serverVerified", null);
        insertEvent(learner.id(), legacyNull, 1, nullVerification);

        var retry = evaluation(List.of(3, 1, 2), true, true);
        retry.put("firstResponse", false);
        insertEvent(learner.id(), later, 2, retry);
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(4, 1, 3, 2), true, true));
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(3, 1, 2), true, false));
        var wrongKc = evaluation(List.of(3, 1, 2), true, true);
        wrongKc.put("kcId", "selection.next_swap.v1");
        insertExcluded(learner.id(), metadata("minigame", "map"), wrongKc);
        var stringCorrect = evaluation(List.of(3, 1, 2), true, true);
        stringCorrect.put("correct", "true");
        insertExcluded(learner.id(), metadata("minigame", "map"), stringCorrect);
        var stringFirst = evaluation(List.of(3, 1, 2), true, true);
        stringFirst.put("firstResponse", "true");
        insertExcluded(learner.id(), metadata("minigame", "map"), stringFirst);
        var stringVerification = evaluation(List.of(3, 1, 2), true, true);
        stringVerification.put("serverVerified", "true");
        insertExcluded(learner.id(), metadata("minigame", "map"), stringVerification);
        var wrongEngine = metadata("minigame", "map");
        wrongEngine.put("engineVersion", "other-engine");
        insertExcluded(learner.id(), wrongEngine, evaluation(List.of(3, 1, 2), true, true));
        insertExcluded(learner.id(), metadata("minigame", "unsupported-source"), evaluation(List.of(3, 1, 2), true, true));

        var request = captureRecommendation(learner.token());
        assertEquals("minigame", request.getHistoryScope());
        assertEquals(List.of(0, 1, 0, 1, 0), request.getHistory().stream().map(AdaptiveGateway.Observation::getResponse).toList());
        assertEquals(List.of(question(List.of(6, 2, 5, 3)), question(List.of(3, 1, 2)), question(List.of(2, 1, 3)),
                question(List.of(3, 2, 1)), question(List.of(4, 2, 3, 1))),
                request.getHistory().stream().map(AdaptiveGateway.Observation::getQuestionId).toList());
    }

    @Test
    void candidateBoardsContainValuesOnlyAndHashToTheirQuestionIds() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(3, 1, 2), true, true));
        var request = captureRecommendation(learner.token());
        assertEquals(3, request.getCandidates().size());
        for (var candidate : request.getCandidates()) {
            JsonNode before = json.valueToTree(candidate.getBefore());
            assertEquals(Set.of("items", "pair", "end", "pass"), fieldNames(before));
            var values = new ArrayList<String>();
            for (var item : before.path("items")) {
                assertEquals(Set.of("value"), fieldNames(item));
                assertTrue(item.path("value").isIntegralNumber());
                values.add(item.path("value").asText());
            }
            assertTrue(before.path("pair").asInt() < before.path("end").asInt());
            assertEquals(1, before.path("pass").asInt());
            String canonical = String.join(",", values) + "|" + before.path("pair").asInt()
                    + "|" + before.path("end").asInt() + "|" + before.path("pass").asInt();
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
            assertEquals("bubble-board-v1:" + digest, candidate.getQuestionId());
        }
        var wire = json.valueToTree(request);
        assertEquals("minigame", wire.path("historyScope").asText());
        assertTrue(wire.path("candidates").get(0).has("before"));
    }

    @Test
    void excludedRowsCannotDisplaceValidHistoryBeforeTheTwoThousandRowCap() throws Exception {
        var learner = register();
        String valid = UUID.randomUUID().toString();
        insertAttempt(learner.id(), valid, metadata(null, "map"), "2026-11-01T00:00:00Z");
        insertEvent(learner.id(), valid, 1, evaluation(List.of(3, 1, 2), false, null));
        String practice = UUID.randomUUID().toString();
        insertAttempt(learner.id(), practice, metadata("supplementary", "map"), "2026-11-03T00:00:00Z");
        bulkEvents(learner.id(), practice, evaluation(List.of(4, 1, 3, 2), true, true), 2001);
        String retryAttempt = UUID.randomUUID().toString();
        insertAttempt(learner.id(), retryAttempt, metadata("minigame", "map"), "2026-11-04T00:00:00Z");
        var retry = evaluation(List.of(3, 1, 2), true, true);
        retry.put("firstResponse", false);
        bulkEvents(learner.id(), retryAttempt, retry, 2001);
        String unverified = UUID.randomUUID().toString();
        insertAttempt(learner.id(), unverified, metadata("minigame", "map"), "2026-11-05T00:00:00Z");
        bulkEvents(learner.id(), unverified, evaluation(List.of(3, 1, 2), true, false), 2001);

        var request = captureRecommendation(learner.token());
        assertEquals(1, request.getHistory().size());
        assertEquals(0, request.getHistory().getFirst().getResponse());
        assertEquals(question(List.of(3, 1, 2)), request.getHistory().getFirst().getQuestionId());
    }

    @Test
    void supplementaryOnlyLearnerDoesNotReachTheFeatureGateway() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(4, 1, 3, 2), true, true));
        var response = recommend(learner.token());
        assertEquals("insufficient_history", response.path("status").asText());
        assertTrue(response.path("predictedCorrectness").isNull());
        verifyNoInteractions(gateway);
    }

    private Set<String> fieldNames(JsonNode node) {
        var names = new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}

/** Shared setup contains no tests and never reads the developer's .env credentials. */
abstract class AdaptiveBubbleContractFixture {
    @Autowired PersistenceFixture fixtures;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService users;
    @MockitoBean AdaptiveGateway gateway;

    record Learner(String id, String token) {}

    @BeforeEach
    void enableFeatures() {
        fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id IN ('practice','adaptive')");
    }

    Learner register() throws Exception {
        String email = "qa.bubble-contract." + UUID.randomUUID() + "@example.test";
        var response = mvc.perform(post("/api/game/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", "Fixture@12345", "fullName", "Contract fixture"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return new Learner(users.byEmail(email).id(), "Bearer " + json.readTree(response).path("token").asText());
    }

    Map<String, Object> metadata(String activity, String source) {
        var value = new LinkedHashMap<String, Object>();
        value.put("engineVersion", "bubble-v1");
        value.put("source", source);
        if (activity != null) value.put("activity", activity);
        if ("supplementary".equals(activity)) value.put("exerciseId", "bubble-short-v1");
        return value;
    }

    Map<String, Object> evaluation(List<Integer> values, boolean correct, Boolean verified) {
        var value = new LinkedHashMap<String, Object>();
        value.put("firstResponse", true);
        value.put("correct", correct);
        value.put("kcId", BubbleTrace.KNOWLEDGE_COMPONENT);
        value.put("opportunity", 1);
        value.put("before", new BubbleTrace(values).snapshot());
        if (verified != null) value.put("serverVerified", verified);
        return value;
    }

    void insertAttempt(String user, String attempt, Map<String, Object> metadata, String arrival) throws Exception {
        fixtures.update("""
                INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
                VALUES (?,?,'bubble',?,CAST(? AS timestamptz),CAST(? AS timestamptz),CAST(? AS timestamptz),'in_progress',0)
                """, user, attempt, json.writeValueAsString(metadata), arrival, arrival, arrival);
    }

    void insertEvent(String user, String attempt, int sequence, Map<String, Object> evaluation) throws Exception {
        fixtures.update("""
                INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at)
                VALUES (?,?,?,?,'move',CURRENT_TIMESTAMP,'{}',?,CURRENT_TIMESTAMP)
                """, user, attempt, sequence, UUID.randomUUID().toString(), json.writeValueAsString(evaluation));
    }

    void insertExcluded(String user, Map<String, Object> metadata, Map<String, Object> evaluation) throws Exception {
        String attempt = UUID.randomUUID().toString();
        insertAttempt(user, attempt, metadata, "2026-11-03T00:00:00Z");
        insertEvent(user, attempt, 1, evaluation);
    }

    void bulkEvents(String user, String attempt, Map<String, Object> evaluation, int count) throws Exception {
        fixtures.update("""
                INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at)
                SELECT ?,?,n,md5(CAST(? AS text)||CAST(n AS text)),'move',CURRENT_TIMESTAMP,'{}',?,CURRENT_TIMESTAMP
                FROM generate_series(1,CAST(? AS integer)) n
                """, user, attempt, attempt, json.writeValueAsString(evaluation), count);
        fixtures.update("UPDATE learning_attempts SET event_count=? WHERE user_id=? AND client_attempt_id=?", count, user, attempt);
    }

    JsonNode recommend(String token) throws Exception {
        String response = mvc.perform(post("/api/game/me/practice/recommendations").header("Authorization", token)
                .contentType("application/json").content(json.writeValueAsString(Map.of("clientRequestId", UUID.randomUUID()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    AdaptiveGateway.Request captureRecommendation(String token) throws Exception {
        when(gateway.recommend(any())).thenReturn(AdaptiveGateway.unavailable("model_not_ready", "test_capture"));
        recommend(token);
        var capture = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway).recommend(capture.capture());
        return capture.getValue();
    }

    String question(List<Integer> values) {
        return edu.algoventure.service.PracticeCatalogService.questionId(new BubbleTrace(values).snapshot());
    }
}
