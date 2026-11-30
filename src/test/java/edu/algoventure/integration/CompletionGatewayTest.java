package edu.algoventure.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CompletionGatewayTest {
    private final ObjectMapper json = new ObjectMapper();

    private ObjectNode ready() {
        return json.createObjectNode().put("status", "ready").put("modelVersion", "fixture")
                .put("predictionTarget", "attempt_pass").put("targetCorrectness", 0.7)
                .put("mediumProbability", 0.91).put("hardProbability", 0.72).put("recommendedDifficulty", "hard");
    }

    @Test void acceptsTheClosestAvailableDifficultyAndPrefersMediumOnATie() {
        assertEquals(new CompletionGateway.Decision("fixture", .91, .72, "hard"),
                CompletionGateway.decision(ready()));
        assertEquals("medium", CompletionGateway.decision(ready().put("mediumProbability", .72)
                .put("recommendedDifficulty", "medium")).recommendedDifficulty());
    }

    @Test void unusableOrInconsistentModelScoresFallBackToRules() {
        assertNull(CompletionGateway.decision(ready().put("status", "model_not_ready")));
        assertNull(CompletionGateway.decision(ready().put("predictionTarget", "first_swap_opportunity")));
        assertNull(CompletionGateway.decision(ready().put("targetCorrectness", .8)));
        assertNull(CompletionGateway.decision(ready().put("recommendedDifficulty", "medium")));
        assertNull(CompletionGateway.decision(ready().putNull("hardProbability")));
        assertNull(CompletionGateway.decision(ready().put("mediumProbability", "0.91")));
        assertNull(CompletionGateway.decision(ready().put("mediumProbability", 1.02)));
    }
}
