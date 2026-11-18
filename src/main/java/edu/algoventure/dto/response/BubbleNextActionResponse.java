package edu.algoventure.dto.response;

import java.util.List;

public record BubbleNextActionResponse(String attemptId, String playedDifficulty,
        boolean completed, int elapsedSeconds, int correctMoves, int incorrectMoves,
        String kind, String targetDifficulty, String source, Double predictedCompletion, String modelVersion, Replay replay) {

    public record Replay(String exerciseId, int version, String difficulty, List<Integer> input,
                         String recommendationId, String modelVersion, String modelArchitecture,
                         String policyVersion, String predictionTarget, double predictedCorrectness) {}
}
