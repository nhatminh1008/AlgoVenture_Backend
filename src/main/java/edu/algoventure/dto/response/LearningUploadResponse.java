package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.enums.AttemptStatus;

import java.util.UUID;

import lombok.Value;

@Value
public class LearningUploadResponse {
    UUID clientAttemptId;
    int acknowledgedSequence;
    AttemptStatus status;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer clientTimeScore;
}
