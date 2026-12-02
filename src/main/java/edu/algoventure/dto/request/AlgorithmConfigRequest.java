package edu.algoventure.dto.request;

import edu.algoventure.domain.game.LessonConfiguration;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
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
    private static final int MIN_CONFIG_TIME_SECONDS = 30;
    private static final String TIME_REQUIRED = "Hãy nhập giới hạn thời gian bằng số nguyên.";
    private static final String TIME_MINIMUM = "Giới hạn thời gian tối thiểu là {value} giây.";
    private static final String TIME_MAXIMUM = "Giới hạn thời gian tối đa là {value} giây.";
    private static final String TIME_WHOLE_SECONDS = "Giới hạn thời gian phải là số nguyên từ 30 đến 86400 giây.";

    @jakarta.validation.constraints.Pattern(regexp = "random|ascending|descending")
    private String sortOrder = "random";
    @NotNull(message = TIME_REQUIRED)
    @Min(value = MIN_CONFIG_TIME_SECONDS, message = TIME_MINIMUM)
    @Max(value = LessonConfiguration.MAX_TIME_SECONDS, message = TIME_MAXIMUM)
    @Digits(integer = 5, fraction = 0, message = TIME_WHOLE_SECONDS)
    private BigDecimal timeLimit;
    private List<Integer> starThresholds;
    @NotNull
    @Size(max = 3)
    private Map<@jakarta.validation.constraints.Pattern(regexp = "easy|medium|hard") String,
            @NotNull(message = TIME_REQUIRED)
            @Min(value = MIN_CONFIG_TIME_SECONDS, message = TIME_MINIMUM)
            @Max(value = LessonConfiguration.MAX_TIME_SECONDS, message = TIME_MAXIMUM)
            @Digits(integer = 5, fraction = 0, message = TIME_WHOLE_SECONDS) BigDecimal>
            timeLimitsByDifficulty = Map.of();
    private boolean hintsAllowed;
    @NotNull
    @Size(max = 25)
    private List<@NotBlank String> prerequisites;
}
