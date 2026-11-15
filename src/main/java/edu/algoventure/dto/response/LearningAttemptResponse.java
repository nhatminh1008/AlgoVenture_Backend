package edu.algoventure.dto.response;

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
    int eventCount;
    String receivedAt;
    String updatedAt;
    List<LearningEventResponse> events;
}
