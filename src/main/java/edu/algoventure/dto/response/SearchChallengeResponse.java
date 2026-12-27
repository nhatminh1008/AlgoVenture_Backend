package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record SearchChallengeResponse(String clientAttemptId, List<Integer> input, int target, int timeLimitSeconds,
                                      String difficulty, @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
}
