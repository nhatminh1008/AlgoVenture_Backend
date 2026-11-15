package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record GameplayActionRequest(
        @NotNull @Pattern(regexp = "[a-z][a-z-]{0,31}") String action,
        @NotNull @Min(0) @Max(126) Integer index,
        @Min(0) @Max(126) Integer target) {
    public GameplayActionRequest(String action, Integer index) {
        this(action, index, null);
    }
}
