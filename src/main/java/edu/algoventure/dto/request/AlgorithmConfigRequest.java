package edu.algoventure.dto.request;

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
    @Min(10)
    @Max(86400)
    private int timeLimit;
    @NotNull
    @Size(min = 3, max = 3)
    private List<@NotNull @Min(1) Integer> starThresholds;
    private boolean hintsAllowed;
    @NotNull
    @Size(max = 25)
    private List<@NotBlank String> prerequisites;
}
