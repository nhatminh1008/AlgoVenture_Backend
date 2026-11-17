package edu.algoventure.dto.request;

import edu.algoventure.domain.game.LessonConfiguration;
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
public class AlgorithmConfigRequest {
    @jakarta.validation.constraints.Pattern(regexp = "random|ascending|descending")
    private String sortOrder = "random";
    @Min(LessonConfiguration.MIN_TIME_SECONDS)
    @Max(LessonConfiguration.MAX_TIME_SECONDS)
    private int timeLimit;
    @NotNull
    @Size(min = 3, max = 3)
    private List<@NotNull @Min(1) Integer> starThresholds;
    private boolean hintsAllowed;
    @NotNull
    @Size(max = 25)
    private List<@NotBlank String> prerequisites;
}
