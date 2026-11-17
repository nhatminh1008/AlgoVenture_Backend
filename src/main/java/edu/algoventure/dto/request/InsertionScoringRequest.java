package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record InsertionScoringRequest(
        @NotNull @Min(1) @Max(10000) Integer pointsPerStep,
        @NotNull @Min(0) @Max(10000) Integer penaltyPerError) {
}
