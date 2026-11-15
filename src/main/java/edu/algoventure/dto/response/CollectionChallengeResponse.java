package edu.algoventure.dto.response;

import java.util.List;

public record CollectionChallengeResponse(String clientAttemptId, List<Integer> input, String difficulty,
                                          int timeLimitSeconds) {
}
