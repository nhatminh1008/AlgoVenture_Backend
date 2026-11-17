package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AchievementRuleRequest(@NotBlank @Size(max = 100) String name,
                                     @NotBlank @Size(max = 255) String description,
                                     @NotNull @Pattern(regexp = "first|region|streak|all") String icon,
                                     @Size(max = 50) String lessonId,
                                     @Min(1) @Max(3) Integer round,
                                     @Min(1) @Max(1280000) Integer minimumScore,
                                     @Min(1) @Max(3) Integer minimumStars,
                                     @NotNull Boolean enabled) {
}
