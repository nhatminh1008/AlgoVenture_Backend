package edu.algoventure.dto.response;

public record CompletionRecommendation(String id, String attemptId, String lessonId, String assignmentId,
        String source, String modelVersion, String predictionTarget, double targetCorrectness,
        String recommendedDifficulty, Double mediumProbability, Double hardProbability, String reasonCode) {}
