package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.domain.game.CollectionMixedTrace;
import java.util.List;

public record CollectionChallengeResponse(String clientAttemptId, List<Integer> input, String difficulty,
                                          int timeLimitSeconds,
                                          @JsonInclude(JsonInclude.Include.NON_NULL) CollectionMixedTrace.Goal goal,
                                          @JsonInclude(JsonInclude.Include.NON_NULL) String sortOrder,
                                          @JsonInclude(JsonInclude.Include.NON_NULL) Integer collectionRulesVersion,
                                          @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
}
