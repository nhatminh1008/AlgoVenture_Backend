package edu.algoventure.dto.request;

import edu.algoventure.enums.AlgorithmDifficulty;

import edu.algoventure.enums.AlgorithmStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UpdateAlgorithmRequest {
    // Optional legacy echo; a different name is rejected by the service.
    @Size(max = 100)
    private String name;
    @NotNull
    private AlgorithmDifficulty difficulty;
    @NotNull
    private AlgorithmStatus status;
    @NotNull
    @Valid
    private AlgorithmConfigRequest config;
    @Valid
    private InsertionScoringRequest scoring;
    private java.time.Instant maintenanceEstimatedEndAt;
    @jakarta.validation.constraints.Positive
    private Integer sceneVersion;
    private Boolean compatibleWithPrevious;

    public UpdateAlgorithmRequest(String name, AlgorithmDifficulty difficulty, AlgorithmStatus status,
                                  AlgorithmConfigRequest config, InsertionScoringRequest scoring) {
        this(name, difficulty, status, config, scoring, null, null, null);
    }
}
