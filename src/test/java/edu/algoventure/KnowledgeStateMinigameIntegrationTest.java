package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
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
@SpringBootTest(properties = {"app.ai.bubble-feature-model-enabled=false", "app.ai.bubble-history-scope=minigame"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class KnowledgeStateMinigameIntegrationTest extends AdaptiveBubbleContractFixture {
    @Test void observedEvidenceIncludesPracticeButModelHistoryRemainsMinigameOnly() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(5, 1, 4, 2, 3), false, true));
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(5, 1, 4, 2, 3), true, true));
        when(gateway.recommend(any())).thenReturn(AdaptiveGateway.unavailable("model_not_ready", "test_capture"));
        var result = json.readTree(mvc.perform(get("/api/game/me/knowledge-state").header("Authorization", learner.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(2, result.path("observationCount").asInt());
        assertEquals(1, result.path("modelObservationCount").asInt());
        assertEquals("minigame", result.path("historyScope").asText());
        assertEquals(.5, result.path("knowledgeComponents").get(0).path("observedCorrectnessRate").asDouble());
        var capture = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway).recommend(capture.capture());
        assertEquals("minigame", capture.getValue().getHistoryScope());
        assertEquals(1, capture.getValue().getHistory().size());
        assertEquals(0, capture.getValue().getHistory().getFirst().getResponse());
    }
}
