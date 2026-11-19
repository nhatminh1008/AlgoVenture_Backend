package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record GuestBubbleTrialRequest(@NotNull UUID id, @Min(0) @Max(7) int completedLevels) {
}
