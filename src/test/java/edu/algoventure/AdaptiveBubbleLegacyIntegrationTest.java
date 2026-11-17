package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest(properties = "app.ai.bubble-feature-model-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdaptiveBubbleLegacyIntegrationTest extends AdaptiveBubbleContractFixture {
    @Test
    void disabledFeatureFlagKeepsLegacyHistoryAndWireShape() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(4, 1, 3, 2), false, true));
        var request = captureRecommendation(learner.token());
        assertNull(request.getHistoryScope());
        assertEquals(1, request.getHistory().size());
        assertEquals(0, request.getHistory().getFirst().getResponse());
        assertEquals(question(List.of(4, 1, 3, 2)), request.getHistory().getFirst().getQuestionId());
        var wire = json.valueToTree(request);
        assertFalse(wire.has("historyScope"));
        for (var candidate : request.getCandidates()) assertNull(candidate.getBefore());
        for (var candidate : wire.path("candidates")) assertFalse(candidate.has("before"));
    }
}
