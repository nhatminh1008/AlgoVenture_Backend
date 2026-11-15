package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class RecommendPracticeRequest {
    @NotNull
    private UUID clientRequestId;
    private UUID assignmentId;
    @Pattern(regexp = "[a-z][a-z0-9-]{0,49}")
    private String lessonId;

    public RecommendPracticeRequest(UUID clientRequestId, UUID assignmentId) {
        this(clientRequestId, assignmentId, null);
    }
}
