package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.integration.AdaptiveGateway;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest(properties = {"app.ai.bubble-feature-model-enabled=false", "app.ai.bubble-history-scope=all_verified_bubble"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class KnowledgeStateIntegrationTest extends AdaptiveBubbleContractFixture {
    JsonNode state(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/game/me/knowledge-state").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test void reportsFirstResponseEvidenceSeparatelyFromReferenceExercisePredictionsWithoutWriting() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(4, 1, 3, 2), false, true));
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(3, 1, 3, 2, 1), true, true));
        var retry = evaluation(List.of(4, 1, 3, 2), true, true);
        retry.put("firstResponse", false);
        insertExcluded(learner.id(), metadata("minigame", "map"), retry);
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(4, 1, 3, 2), true, false));
        when(gateway.recommend(any())).thenAnswer(call -> {
            AdaptiveGateway.Request input = call.getArgument(0);
            var first = input.getCandidates().getFirst();
            var result = new AdaptiveGateway.Result("ready", first.getId(), .7, "fixture-simplekt",
                    "target-correctness-v1:0.70", "experimental_target_correctness", 2, 0,
                    "first_swap_opportunity", "bubble-board-v1", "bubble", "fixture", false, "simplekt");
            result.setExperimental(true);
            result.setQualityValidated(false);
            result.setCandidatePredictions(input.getCandidates().stream().map(candidate ->
                    new AdaptiveGateway.CandidatePrediction(candidate.getId(), candidate.getQuestionId(), candidate.getKcId(), .7)).toList());
            return result;
        });
        int before = fixtures.scalar("SELECT count(*) FROM adaptive_recommendations WHERE user_id=?", Integer.class, learner.id());
        var value = state(learner.token());
        assertEquals("ready", value.path("modelStatus").asText());
        assertEquals("simplekt", value.path("modelArchitecture").asText());
        assertTrue(value.path("experimental").asBoolean());
        assertFalse(value.path("qualityValidated").asBoolean());
        assertEquals(2, value.path("observationCount").asInt());
        var component = value.path("knowledgeComponents").get(0);
        assertEquals(1, component.path("correctCount").asInt());
        assertEquals(.5, component.path("observedCorrectnessRate").asDouble());
        assertEquals(.7, component.path("predictedCorrectnessMean").asDouble(), 1e-12);
        assertEquals(3, component.path("referenceExerciseCount").asInt());
        assertFalse(value.has("mastery"));
        assertEquals(before, fixtures.scalar("SELECT count(*) FROM adaptive_recommendations WHERE user_id=?", Integer.class, learner.id()));
        var capture = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway).recommend(capture.capture());
        assertEquals("all_verified_bubble", capture.getValue().getHistoryScope());
        assertNotNull(capture.getValue().getHistory().getFirst().getBefore());
    }

    @Test void requiresAuthenticationAndDoesNotBorrowAnotherLearnersHistory() throws Exception {
        mvc.perform(get("/api/game/me/knowledge-state")).andExpect(status().isUnauthorized());
        var first = register();
        insertExcluded(first.id(), metadata("minigame", "map"), evaluation(List.of(4, 1, 3, 2), true, true));
        var second = register();
        var value = state(second.token());
        assertEquals("insufficient_history", value.path("modelStatus").asText());
        assertEquals(0, value.path("observationCount").asInt());
        assertTrue(value.path("knowledgeComponents").get(0).path("observedCorrectnessRate").isNull());
        assertTrue(value.path("knowledgeComponents").get(0).path("predictedCorrectnessMean").isNull());
        verifyNoInteractions(gateway);
        mvc.perform(get("/api/game/me/knowledge-state?lessonId=unknown").header("Authorization", second.token()))
                .andExpect(status().isNotFound());
    }

    @Test void unavailableModelRetainsObservedEvidenceAndDisabledAdaptiveDoesNotCallIt() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(4, 1, 3, 2), true, true));
        when(gateway.recommend(any())).thenReturn(AdaptiveGateway.unavailable("temporarily_unavailable", "service_unavailable"));
        var value = state(learner.token());
        assertEquals("temporarily_unavailable", value.path("modelStatus").asText());
        assertEquals(1., value.path("knowledgeComponents").get(0).path("observedCorrectnessRate").asDouble());
        assertTrue(value.path("knowledgeComponents").get(0).path("predictedCorrectnessMean").isNull());
        reset(gateway);
        fixtures.update("UPDATE feature_toggles SET enabled=false WHERE id='adaptive'");
        assertEquals("adaptive_disabled", state(learner.token()).path("reasonCode").asText());
        verifyNoInteractions(gateway);
    }

    @Test void genericKnowledgeEvidenceFiltersRetriesBeforeWindowLimit() throws Exception {
        var learner = register();
        String attempt = java.util.UUID.randomUUID().toString();
        fixtures.update("""
                INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
                VALUES (?,?,'linear','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'in_progress',0)
                """, learner.id(), attempt);
        var evaluation = new java.util.LinkedHashMap<String, Object>();
        evaluation.put("lessonId", "linear");
        evaluation.put("kcId", "linear.next_action.v1");
        evaluation.put("encodingVersion", "game-state-v1");
        evaluation.put("predictionTarget", "next_action");
        evaluation.put("questionId", "game-state-v1:" + "a".repeat(64));
        evaluation.put("serverVerified", true);
        evaluation.put("firstResponse", true);
        evaluation.put("correct", false);
        insertEvent(learner.id(), attempt, 1, evaluation);
        String retries = java.util.UUID.randomUUID().toString();
        fixtures.update("""
                INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
                VALUES (?,?,'linear','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'in_progress',0)
                """, learner.id(), retries);
        evaluation.put("firstResponse", false);
        evaluation.put("correct", true);
        bulkEvents(learner.id(), retries, evaluation, 2001);
        var result = json.readTree(mvc.perform(get("/api/game/me/knowledge-state?lessonId=linear").header("Authorization", learner.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, result.path("observationCount").asInt());
        assertEquals(0., result.path("knowledgeComponents").get(0).path("observedCorrectnessRate").asDouble());
        verifyNoInteractions(gateway);
    }
}
