package edu.algoventure.dto.response;

public record LessonAttemptScore(String clientAttemptId, Long configurationVersion, int validMoves,
                                 int verifiedErrors, Integer score, int stars) {
}
