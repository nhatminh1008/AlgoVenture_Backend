package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.service.AdaptiveService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest(properties = "app.ai.bubble-history-scope=minigame")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdaptiveBubbleFocusIntegrationTest extends AdaptiveBubbleContractFixture {
    private static final List<Integer> RIGHT = List.of(1, 2, 3, 5, 4);
    @Autowired AdaptiveService adaptive;

    @Test
    void repeatVerifiedRightErrorsRestrictTheReplayAndPersistItsExplanation() throws Exception {
        var learner = register();
        UUID attempt = rightErrors(learner.id(), true);
        when(gateway.recommend(any())).thenAnswer(call -> ready(call.getArgument(0)));

        var replay = adaptive.recommendBubbleReplay(learner.id(), attempt, GameDifficulty.EASY);
        assertEquals("bubble-right-5-v1", replay.exerciseId());
        assertEquals(RIGHT, replay.input());
        assertEquals("right", replay.practiceFocus());
        assertEquals(replay, adaptive.recommendBubbleReplay(learner.id(), attempt, GameDifficulty.EASY));

        var request = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway).recommend(request.capture());
        assertEquals(Boolean.TRUE, request.getValue().getAllowUnmappedCandidates());
        assertEquals(List.of("bubble-right-5-v1"), request.getValue().getCandidates().stream()
                .map(AdaptiveGateway.Candidate::getId).toList());
    }

    @Test
    void returnsToTheStandardBankWhenTheFocusHasNoTrainedCandidate() throws Exception {
        var learner = register();
        UUID attempt = rightErrors(learner.id(), true);
        when(gateway.recommend(any())).thenAnswer(call -> {
            AdaptiveGateway.Request request = call.getArgument(0);
            return Boolean.TRUE.equals(request.getAllowUnmappedCandidates())
                    ? AdaptiveGateway.unavailable("model_not_ready", "no_supported_focus_exercises") : ready(request);
        });
        var replay = adaptive.recommendBubbleReplay(learner.id(), attempt, GameDifficulty.EASY);
        assertEquals("bubble-5-v2", replay.exerciseId());
        assertNull(replay.practiceFocus());
        var requests = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway, times(2)).recommend(requests.capture());
        assertEquals(Boolean.TRUE, requests.getAllValues().getFirst().getAllowUnmappedCandidates());
        assertNull(requests.getAllValues().getLast().getAllowUnmappedCandidates());
    }

    @Test
    void ignoresRetriesSupplementaryResponsesAndMissingVerificationWhenChoosingAFocus() throws Exception {
        var learner = register();
        UUID attempt = rightErrors(learner.id(), null);
        var retry = evaluation(RIGHT, false, true);
        retry.put("firstResponse", false);
        insertEvent(learner.id(), attempt.toString(), 3, retry);
        insertEvent(learner.id(), attempt.toString(), 4, evaluation(RIGHT, false, true));
        insertExcluded(learner.id(), metadata("supplementary", "map"), evaluation(RIGHT, false, true));
        when(gateway.recommend(any())).thenAnswer(call -> ready(call.getArgument(0)));

        var replay = adaptive.recommendBubbleReplay(learner.id(), attempt, GameDifficulty.EASY);
        assertEquals("bubble-5-v2", replay.exerciseId());
        assertNull(replay.practiceFocus());
        var request = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
        verify(gateway).recommend(request.capture());
        assertNull(request.getValue().getAllowUnmappedCandidates());
    }

    private UUID rightErrors(String learnerId, Boolean verified) throws Exception {
        UUID attempt = UUID.randomUUID();
        insertAttempt(learnerId, attempt.toString(), metadata("minigame", "map"), "2026-11-02T00:00:00Z");
        insertEvent(learnerId, attempt.toString(), 1, evaluation(RIGHT, false, verified));
        UUID earlier = UUID.randomUUID();
        insertAttempt(learnerId, earlier.toString(), metadata("minigame", "map"), "2026-11-01T00:00:00Z");
        insertEvent(learnerId, earlier.toString(), 1, evaluation(RIGHT, false, verified));
        return attempt;
    }

    private static AdaptiveGateway.Result ready(AdaptiveGateway.Request request) {
        return new AdaptiveGateway.Result("ready", request.getCandidates().getFirst().getId(), .68, "focus-fixture",
                "target-correctness-v1:0.70", "experimental_target_correctness", request.getHistory().size(), 0,
                "first_swap_opportunity", "bubble-board-v1", "bubble", "simplekt", false, "simplekt");
    }
}
