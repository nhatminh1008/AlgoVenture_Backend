package edu.algoventure.dto.response;

import edu.algoventure.integration.AdaptiveGateway;
import java.util.List;

/** Model estimates concern the reference exercise bank, not directly observed mastery. */
public record KnowledgeStateResponse(
        int schemaVersion, String lessonId, String asOf, int historyWindowLimit, int observationCount,
        int modelObservationCount, String historyScope,
        String modelStatus, String reasonCode, String modelVersion, String modelArchitecture,
        String predictionTarget, Boolean experimental, Boolean qualityValidated,
        Integer historyUsed, Integer historySkipped,
        List<Component> knowledgeComponents, List<AdaptiveGateway.CandidatePrediction> candidatePredictions,
        List<String> limitations) {
    public record Component(String kcId, int observationCount, int correctCount, Double observedCorrectnessRate,
                            Double predictedCorrectnessMean, Double predictedCorrectnessMin,
                            Double predictedCorrectnessMax, int referenceExerciseCount) {}
}
