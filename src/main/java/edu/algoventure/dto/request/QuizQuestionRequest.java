package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class QuizQuestionRequest {
    @NotBlank
    @Size(max = 100)
    private String id;
    @NotNull
    @Size(max = 2000)
    private String prompt;
    @NotNull
    @Size(min = 2, max = 6)
    private List<@NotNull @Valid QuizOptionRequest> options;
    @NotNull
    @Size(max = 100)
    private String correctOptionId;
    @NotNull
    @Size(max = 2000)
    private String explanation;
    @Min(1)
    @Max(20)
    private int points;
}
