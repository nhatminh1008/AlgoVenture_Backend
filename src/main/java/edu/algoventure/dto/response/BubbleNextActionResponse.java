package edu.algoventure.dto.response;

public record BubbleNextActionResponse(String attemptId, String playedDifficulty,
        boolean completed, int elapsedSeconds, int correctMoves, int incorrectMoves,
        String kind, String targetDifficulty, String source, Double predictedCompletion, String modelVersion) {}
