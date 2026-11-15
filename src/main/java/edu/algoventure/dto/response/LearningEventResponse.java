package edu.algoventure.dto.response;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

@Value
public class LearningEventResponse {
    JsonNode event;
    JsonNode evaluation;
    String receivedAt;
}
