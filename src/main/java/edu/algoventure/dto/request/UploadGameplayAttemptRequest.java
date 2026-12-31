package edu.algoventure.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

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

@JsonIgnoreProperties("difficultyRecommendationId")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UploadGameplayAttemptRequest {
    @Min(1)
    @Max(1)
    private int schemaVersion;
    @NotNull
    @Pattern(regexp = "gameplay-v1")
    private String engineVersion;
    @NotNull
    @Pattern(regexp = "[a-z][a-z0-9-]{0,49}")
    private String lessonId;
    @NotNull
    @Pattern(regexp = "play")
    private String mode;
    @NotNull
    private PracticeSource source;
    private UUID assignmentId;
    @Pattern(regexp = "supplementary")
    private String activity;
    @Size(max = 80)
    private String exerciseId;
    private UUID recommendationId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID serverChallengeId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private JsonNode inputSnapshot;
    @NotNull
    private GameDifficulty difficulty;
    @Min(1)
    @Max(3)
    private int stage;
    @NotNull
    private Instant startedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Min(1)
    private Integer timingRulesVersion;
    @NotNull
    @Size(max = 10000)
    private List<@NotNull @Valid GameplayEventRequest> events;

    // Optional on the terminal upload. IDs, lesson and stage come from the verified log.
    @Valid
    private Completion completion;

    public record Completion(@Size(max = 128) List<@NotNull @Valid GameplayActionRequest> actions,
                             @Min(0) @Max(0) int mapStage) {}
}
