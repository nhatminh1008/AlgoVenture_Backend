package edu.algoventure.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

@Component
public class CompletionGateway {
    private static final double TARGET = 0.70;
    private final RestClient client;
    private final String url;

    public record Observation(String lessonId, String difficulty, boolean verifiedPassed, int verifiedMistakes,
                              int verifiedFirstCorrect, int verifiedFirstIncorrect,
                              @JsonInclude(JsonInclude.Include.ALWAYS) Double elapsedFraction) {}

    public record Decision(String modelVersion, double mediumProbability, double hardProbability,
                           String recommendedDifficulty) {}

    private record Request(int schemaVersion, String lessonId, List<Observation> history) {}

    public CompletionGateway(@Value("${app.ai.url:}") String url, RestClient.Builder builder) {
        this.url = url.replaceAll("/+$", "");
        var transport = new SimpleClientHttpRequestFactory();
        transport.setConnectTimeout(2000);
        transport.setReadTimeout(3000);
        this.client = builder.requestFactory(transport).build();
    }

    public Decision recommend(String lessonId, List<Observation> history) {
        if (url.isBlank() || history.isEmpty()) return null;
        try {
            var response = client.post().uri(url + "/v1/completion/recommendation")
                    .body(new Request(1, lessonId, history)).retrieve().body(JsonNode.class);
            return decision(response);
        } catch (RestClientException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    static Decision decision(JsonNode response) {
        if (response == null || !"ready".equals(response.path("status").asText())
                || !"attempt_pass".equals(response.path("predictionTarget").asText())
                || !response.path("modelVersion").isTextual() || response.path("modelVersion").asText().isBlank()
                || !response.path("targetCorrectness").isNumber() || response.path("targetCorrectness").asDouble() != TARGET)
            return null;
        var medium = response.path("mediumProbability");
        var hard = response.path("hardProbability");
        if (!probability(medium) || !probability(hard)) return null;
        String closest = Math.abs(hard.asDouble() - TARGET) < Math.abs(medium.asDouble() - TARGET) ? "hard" : "medium";
        if (!closest.equals(response.path("recommendedDifficulty").asText())) return null;
        return new Decision(response.path("modelVersion").asText(), medium.asDouble(), hard.asDouble(), closest);
    }

    private static boolean probability(JsonNode value) {
        return value.isNumber() && value.asDouble() >= 0 && value.asDouble() <= 1;
    }
}
