package edu.algoventure.dto.response;

import edu.algoventure.enums.AttemptStatus;

import java.util.UUID;

import lombok.Value;

@Value
public class LearningUploadResponse {
    UUID clientAttemptId;
    int acknowledgedSequence;
    AttemptStatus status;
}
