package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.enums.AttemptStatus;

import java.util.List;
import java.util.UUID;

import lombok.Value;

@Value
public class LearningAttemptResponse {
    UUID clientAttemptId;
    JsonNode metadata;
    AttemptStatus status;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer clientTimeScore;
    int eventCount;
    String receivedAt;
    String updatedAt;
    List<LearningEventResponse> events;
}
