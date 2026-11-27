package edu.algoventure.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class BubbleChallengeResponse {
    String clientAttemptId;
    List<Integer> input;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String difficulty;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer timeLimitSeconds;
    String sortOrder;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Long elapsedSinceIssueMs;
}
