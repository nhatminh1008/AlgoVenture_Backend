package edu.algoventure.dto.response;

import java.util.List;

public record SearchChallengeResponse(String clientAttemptId, List<Integer> input, int target, int timeLimitSeconds,
                                      String difficulty) {
}
