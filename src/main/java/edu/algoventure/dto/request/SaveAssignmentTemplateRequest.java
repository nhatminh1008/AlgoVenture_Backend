package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public record SaveAssignmentTemplateRequest(
    @NotBlank @Size(max = 100) String title,
    @NotNull @Size(max = 1000) String description,
    @NotEmpty @Size(max = 25) List<@NotBlank String> algorithmIds,
    @Size(max = 25) Map<String, @NotNull @Valid AssignmentLessonConfigRequest> algorithmConfigs) {
}
