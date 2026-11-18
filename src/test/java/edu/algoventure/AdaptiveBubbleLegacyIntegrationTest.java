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
@SpringBootTest(properties = {"app.ai.bubble-feature-model-enabled=false", "app.ai.bubble-history-scope=all_verified_bubble"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdaptiveBubbleLegacyIntegrationTest extends AdaptiveBubbleContractFixture {
    @Test
    void simpleKtUsesVerifiedHistoryAndCanonicalBoardsForQuestionEncoding() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(4, 1, 3, 2), false, true));
        var request = captureRecommendation(learner.token());
        assertEquals("all_verified_bubble", request.getHistoryScope());
        assertEquals(1, request.getHistory().size());
        assertEquals(0, request.getHistory().getFirst().getResponse());
        assertEquals(question(List.of(4, 1, 3, 2)), request.getHistory().getFirst().getQuestionId());
        var wire = json.valueToTree(request);
        assertEquals("all_verified_bubble", wire.path("historyScope").asText());
        assertNotNull(request.getHistory().getFirst().getBefore());
        for (var candidate : wire.path("candidates")) {
            assertTrue(candidate.has("before"));
            assertTrue(candidate.path("before").path("items").get(0).has("value"));
            assertFalse(candidate.path("before").path("items").get(0).has("id"));
        }
    }

    @Test
    void simpleKtRejectsUnverifiedAndRetryRowsBeforeTheHistoryLimit() throws Exception {
        var learner = register();
        insertExcluded(learner.id(), metadata("minigame", "map"), evaluation(List.of(3, 1, 2), true, true));
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(List.of(4, 1, 3, 2), false, true));
        String invalidAttempt = java.util.UUID.randomUUID().toString();
        insertAttempt(learner.id(), invalidAttempt, metadata("minigame", "map"), "2026-11-04T00:00:00Z");
        bulkEvents(learner.id(), invalidAttempt, evaluation(List.of(3, 1, 2), true, false), 2001);
        String retryAttempt = java.util.UUID.randomUUID().toString();
        insertAttempt(learner.id(), retryAttempt, metadata("supplementary", "map"), "2026-11-05T00:00:00Z");
        var retry = evaluation(List.of(4, 1, 3, 2), true, true);
        retry.put("firstResponse", false);
        bulkEvents(learner.id(), retryAttempt, retry, 2001);

        var request = captureRecommendation(learner.token());
        assertEquals("all_verified_bubble", request.getHistoryScope());
        assertEquals(2, request.getHistory().size());
        assertEquals(java.util.Set.of(question(List.of(3, 1, 2)), question(List.of(4, 1, 3, 2))),
                request.getHistory().stream().map(row -> row.getQuestionId()).collect(java.util.stream.Collectors.toSet()));
    }
}
