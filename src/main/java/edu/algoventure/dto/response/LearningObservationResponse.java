package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Value;

@Value
@AllArgsConstructor
public class LearningObservationResponse {
    String eventId;
    int sequence;
    String occurredAt;
    String receivedAt;
    int elapsedMs;
    String kcId;
    int response;
    Integer opportunity;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String questionId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String encodingVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String predictionTarget;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Boolean serverVerified;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Boolean inputVerified;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String inputProvenance;

    public LearningObservationResponse(String eventId, int sequence, String occurredAt, String receivedAt,
                                       int elapsedMs, String kcId, int response, Integer opportunity) {
        this(eventId, sequence, occurredAt, receivedAt, elapsedMs, kcId, response, opportunity,
                null, null, null, null, null, null);
    }
}
