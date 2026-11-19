package edu.algoventure.dto.request;

import edu.algoventure.domain.game.LessonConfiguration;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(value = "starThresholds", allowSetters = true)
public class AlgorithmConfigRequest {
    @jakarta.validation.constraints.Pattern(regexp = "random|ascending|descending")
    private String sortOrder = "random";
    @Min(LessonConfiguration.MIN_TIME_SECONDS)
    @Max(LessonConfiguration.MAX_TIME_SECONDS)
    private int timeLimit;
    private List<Integer> starThresholds;
    @NotNull
    @Size(max = 3)
    private Map<@jakarta.validation.constraints.Pattern(regexp = "easy|medium|hard") String,
            @NotNull @Min(LessonConfiguration.MIN_TIME_SECONDS) @Max(LessonConfiguration.MAX_TIME_SECONDS) Integer>
            timeLimitsByDifficulty = Map.of();
    private boolean hintsAllowed;
    @NotNull
    @Size(max = 25)
    private List<@NotBlank String> prerequisites;
}
