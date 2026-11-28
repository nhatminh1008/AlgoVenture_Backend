package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SaveQuizTemplateRequest(
        @NotBlank @Size(max = 100) String title,
        @NotNull @Size(max = 1000) String description,
        @NotNull @Size(max = 50) List<@NotNull @Valid QuizQuestionRequest> questions) {}
