package edu.algoventure.dto.response;

public record LessonAttemptScore(String clientAttemptId, Long configurationVersion, int validMoves,
                                 int verifiedErrors, Integer score, int stars, Integer timeScore) {
    public LessonAttemptScore(String clientAttemptId, Long configurationVersion, int validMoves,
                              int verifiedErrors, Integer score, int stars) {
        this(clientAttemptId, configurationVersion, validMoves, verifiedErrors, score, stars, null);
    }
}
