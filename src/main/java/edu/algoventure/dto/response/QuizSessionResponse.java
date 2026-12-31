package edu.algoventure.dto.response;

import java.time.Instant;
import java.util.List;

/** A settled session returns only its receipt. A working session never reveals the key. */
public record QuizSessionResponse(
        String clientAttemptId,
        Instant startedAt,
        Instant expiresAt,
        Instant serverTime,
        Instant savedAt,
        long revision,
        List<LearnerQuestionResponse> questions,
        List<QuizSubmissionAnswerResponse> answers,
        QuizSubmissionResponse submission) {
}
