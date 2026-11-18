package edu.algoventure.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;

import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

@Component
public class AdaptiveGateway {
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Observation {
        private String questionId;
        private String kcId;
        private int response;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private Map<String, Object> before;

        public Observation(String questionId, String kcId, int response) {
            this(questionId, kcId, response, null);
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Candidate {
        private String id;
        private String questionId;
        private String kcId;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private Map<String, Object> before;

        public Candidate(String id, String questionId, String kcId) {
            this(id, questionId, kcId, null);
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Request {
        private int schemaVersion;
        private String predictionTarget;
        private String encodingVersion;
        private List<Observation> history;
        private List<Candidate> candidates;
        private String lessonId;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private String historyScope;

        public Request(int schemaVersion, String predictionTarget, String encodingVersion,
                       List<Observation> history, List<Candidate> candidates, String lessonId) {
            this(schemaVersion, predictionTarget, encodingVersion, history, candidates, lessonId, null);
        }

        public Request(int schemaVersion, String predictionTarget, String encodingVersion,
                       List<Observation> history, List<Candidate> candidates) {
            this(schemaVersion, predictionTarget, encodingVersion, history, candidates, "bubble");
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Result {
        private String status;
        private String exerciseId;
        private Double predictedCorrectness;
        private String modelVersion;
        private String policyVersion;
        private String reasonCode;
        private Integer historyUsed;
        private Integer historySkipped;
        private String predictionTarget;
        private String encodingVersion;
        private String lessonId;
        private String modelId;
        private Boolean testOnly;
        private String modelArchitecture;
        private List<CandidatePrediction> candidatePredictions;
        private Boolean experimental;
        private Boolean qualityValidated;
        private String deploymentPurpose;

        public Result(String status, String exerciseId, Double predictedCorrectness, String modelVersion, String policyVersion, String reasonCode,
                      Integer historyUsed, Integer historySkipped, String predictionTarget, String encodingVersion,
                      String lessonId, String modelId, Boolean testOnly, String modelArchitecture) {
            this(status, exerciseId, predictedCorrectness, modelVersion, policyVersion, reasonCode, historyUsed, historySkipped,
                    predictionTarget, encodingVersion, lessonId, modelId, testOnly, modelArchitecture, null, null, null, null);
        }

        public Result(String status, String exerciseId, Double predictedCorrectness, String modelVersion, String policyVersion, String reasonCode,
                      Integer historyUsed, Integer historySkipped, String predictionTarget, String encodingVersion,
                      String lessonId, String modelId, Boolean testOnly) {
            this(status, exerciseId, predictedCorrectness, modelVersion, policyVersion, reasonCode, historyUsed, historySkipped,
                    predictionTarget, encodingVersion, lessonId, modelId, testOnly, null);
        }

        public Result(String status, String exerciseId, Double predictedCorrectness, String modelVersion, String policyVersion, String reasonCode,
                      Integer historyUsed, Integer historySkipped, String predictionTarget, String encodingVersion) {
            this(status, exerciseId, predictedCorrectness, modelVersion, policyVersion, reasonCode, historyUsed, historySkipped,
                    predictionTarget, encodingVersion, null, null, null);
        }

        public Result(String status, String exerciseId, Double predictedCorrectness, String modelVersion, String policyVersion, String reasonCode) {
            this(status, exerciseId, predictedCorrectness, modelVersion, policyVersion, reasonCode, null, null, null, null);
        }

        public Result(String status, String exerciseId, Double predictedCorrectness, String modelVersion, String policyVersion, String reasonCode,
                      Integer historyUsed, Integer historySkipped) {
            this(status, exerciseId, predictedCorrectness, modelVersion, policyVersion, reasonCode, historyUsed, historySkipped, null, null);
        }
    }

    public record CandidatePrediction(String exerciseId, String questionId, String kcId, Double predictedCorrectness) {}

    public final String url;

    public final ObjectMapper json;
    private final boolean allowTestArtifacts;
    private final String expectedArchitecture;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public record BubblePassProbabilities(String modelVersion, Map<String, Double> probabilities) {}

    public BubblePassProbabilities bubblePassProbabilities(List<? extends Map<String, ?>> history, List<String> candidates) {
        if (url.isBlank()) return null;
        try {
            var request = HttpRequest.newBuilder(URI.create(url.replaceAll("/+$", "") + "/v1/bubble/pass-probabilities"))
                    .timeout(Duration.ofSeconds(3)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of(
                            "schemaVersion", 1, "predictionTarget", "bubble_level_completion", "history", history,
                            "candidates", candidates)))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return null;
                byte[] bytes = body.readNBytes(8193);
                if (bytes.length > 8192) return null;
                var node = json.readTree(bytes);
                if (!"ready".equals(node.path("status").asText())
                        || !"bubble_level_completion".equals(node.path("predictionTarget").asText())
                        || !node.path("modelVersion").isTextual() || node.path("modelVersion").asText().isBlank())
                    return null;
                var values = new LinkedHashMap<String, Double>();
                for (String candidate : candidates) {
                    var value = node.path("probabilities").path(candidate);
                    if (!value.isNumber() || !Double.isFinite(value.asDouble())
                            || value.asDouble() < 0 || value.asDouble() > 1) return null;
                    values.put(candidate, value.asDouble());
                }
                return new BubblePassProbabilities(node.path("modelVersion").asText(), values);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception invalidResponse) {
            return null;
        }
    }

    public AdaptiveGateway(String url, ObjectMapper json) {
        this(url, json, false);
    }

    public AdaptiveGateway(String url, ObjectMapper json, boolean allowTestArtifacts) {
        this(url, json, allowTestArtifacts, "");
    }

    @Autowired
    public AdaptiveGateway(@Value("${app.ai.url:}") String url, ObjectMapper json,
                           @Value("${app.ai.allow-test-artifacts:false}") boolean allowTestArtifacts,
                           @Value("${app.ai.expected-model-architecture:}") String expectedArchitecture) {
        this.url = url;
        this.json = json;
        this.allowTestArtifacts = allowTestArtifacts;
        this.expectedArchitecture = expectedArchitecture.trim();
    }

    public Result recommend(Request input) {
        if (input == null || input.getSchemaVersion() != 1 || input.getPredictionTarget() == null
                || input.getPredictionTarget().isBlank() || input.getEncodingVersion() == null
                || input.getEncodingVersion().isBlank() || input.getHistory() == null || input.getCandidates() == null)
            return unavailable("model_not_ready", "incompatible_model_contract");
        if (url.isBlank()) return unavailable("model_not_ready", "model_not_configured");
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(url.replaceAll("/+$", "") + "/v1/recommendations").toURL().openConnection();
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(3000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (var output = connection.getOutputStream()) {
                output.write(json.writeValueAsBytes(input));
            }
            if (connection.getResponseCode() != 200)
                return unavailable("temporarily_unavailable", "service_unavailable");
            byte[] body;
            try (var stream = connection.getInputStream()) {
                body = stream.readNBytes(65537);
            }
            if (body.length > 65536) return unavailable("temporarily_unavailable", "invalid_model_response");
            var result = json.readValue(new String(body, StandardCharsets.UTF_8), Result.class);
            if (!allowTestArtifacts && (Boolean.TRUE.equals(result.getTestOnly())
                    || "synthetic_transport_test".equals(result.getReasonCode())))
                return unavailable("model_not_ready", "test_artifact_not_allowed");
            if (!Set.of("ready", "model_not_ready", "insufficient_history", "temporarily_unavailable").contains(Objects.toString(result.getStatus(), "")))
                return unavailable("temporarily_unavailable", "invalid_model_response");
            if ("ready".equals(result.getStatus()) && !expectedArchitecture.isBlank()
                    && !expectedArchitecture.equals(result.getModelArchitecture()))
                return unavailable("model_not_ready", "unexpected_model_architecture");
            if (result.getStatus().equals("ready") && (result.getPredictedCorrectness() == null
                    || !Double.isFinite(result.getPredictedCorrectness()) || result.getPredictedCorrectness() < 0 || result.getPredictedCorrectness() > 1
                    || result.getModelVersion() == null || result.getModelVersion().isBlank()
                    || !input.getPredictionTarget().equals(result.getPredictionTarget())
                    || !input.getEncodingVersion().equals(result.getEncodingVersion())
                    || (input.getLessonId() != null && (!"bubble".equals(input.getLessonId()) || result.getLessonId() != null)
                    && !input.getLessonId().equals(result.getLessonId()))
                    || !"target-correctness-v1:0.70".equals(result.getPolicyVersion())
                    || (("experimental_target_correctness".equals(result.getReasonCode()) || Boolean.TRUE.equals(result.getTestOnly())) &&
                    (result.getHistoryUsed() == null || result.getHistoryUsed() < 1 || result.getHistoryUsed() > input.getHistory().size()
                            || result.getHistorySkipped() == null || result.getHistorySkipped() < 0 || result.getHistorySkipped() > input.getHistory().size()
                            || result.getHistoryUsed() + result.getHistorySkipped() > input.getHistory().size()))
                    || input.getCandidates().stream().noneMatch(c -> c.getId().equals(result.getExerciseId()))
                    || !validCandidatePredictions(input, result)))
                return unavailable("temporarily_unavailable", "invalid_model_response");
            return result;
        } catch (Exception e) {
            return unavailable("temporarily_unavailable", "service_unavailable");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean validCandidatePredictions(Request input, Result result) {
        var predictions = result.getCandidatePredictions();
        // Older services may omit scores; the knowledge-state endpoint will report them unavailable.
        if (predictions == null) return true;
        if (predictions.size() != input.getCandidates().size()) return false;
        var byId = new HashMap<String, Candidate>();
        input.getCandidates().forEach(candidate -> byId.put(candidate.getId(), candidate));
        var seen = new HashSet<String>();
        CandidatePrediction selected = null;
        for (var prediction : predictions) {
            if (prediction == null || !seen.add(prediction.exerciseId())) return false;
            var candidate = byId.get(prediction.exerciseId());
            if (candidate == null || !Objects.equals(candidate.getQuestionId(), prediction.questionId())
                    || !Objects.equals(candidate.getKcId(), prediction.kcId())
                    || prediction.predictedCorrectness() == null || !Double.isFinite(prediction.predictedCorrectness())
                    || prediction.predictedCorrectness() < 0 || prediction.predictedCorrectness() > 1) return false;
            if (prediction.exerciseId().equals(result.getExerciseId())) selected = prediction;
        }
        return selected != null && Math.abs(selected.predictedCorrectness() - result.getPredictedCorrectness()) <= 1e-8;
    }

    public static Result unavailable(String status, String reason) {
        return new Result(status, null, null, null, "target-correctness-v1:0.70", reason);
    }
}
