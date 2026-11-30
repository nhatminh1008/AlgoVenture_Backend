package edu.algoventure.dto.request;

import edu.algoventure.domain.game.LessonConfiguration;
import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.enums.PracticeSource;

import edu.algoventure.enums.GameDifficulty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UploadBubbleAttemptRequest {
    @Min(1)
    @Max(1)
    private int schemaVersion;
    @NotNull
    @Pattern(regexp = "bubble-v1")
    private String engineVersion;
    @NotNull
    @Pattern(regexp = "bubble")
    private String lessonId;
    @NotNull
    @Pattern(regexp = "play")
    private String mode;
    @NotNull
    private PracticeSource source;
    private UUID assignmentId;
    @NotNull
    private GameDifficulty difficulty;
    @NotNull
    @Size(min = 2, max = 8)
    private List<@NotNull @Min(-99) @Max(99) Integer> input;
    @NotNull
    private Instant startedAt;
    @NotNull
    @Size(max = 2000)
    private List<@NotNull @Valid BubbleEventRequest> events;
    @Pattern(regexp = "supplementary")
    private String activity;
    @Size(max = 80)
    private String exerciseId;
    private UUID recommendationId;
    @Min(LessonConfiguration.MIN_TIME_SECONDS)
    @Max(LessonConfiguration.MAX_TIME_SECONDS)
    private Integer timeLimitSeconds;
    @Pattern(regexp = "ascending|descending")
    private String sortOrder;
    private UUID guestTrialId;
    @Min(1)
    @Max(1)
    private Integer timingRulesVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID difficultyRecommendationId;
}
