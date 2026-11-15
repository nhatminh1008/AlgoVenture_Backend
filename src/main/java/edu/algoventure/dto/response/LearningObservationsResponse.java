package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

import lombok.Value;

@Value
public class LearningObservationsResponse {
    int schemaVersion;
    UUID clientAttemptId;
    JsonNode metadata;
    String modelStatus;
    Double mastery;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    KnowledgeComponentResponse knowledgeComponent;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    ObservationSupportResponse support;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer decisions;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer correctDecisions;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer retryDecisions;
    List<LearningObservationResponse> observations;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> limitations;
}
