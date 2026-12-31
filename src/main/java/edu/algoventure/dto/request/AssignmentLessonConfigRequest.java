package edu.algoventure.dto.request;

import edu.algoventure.enums.GameDifficulty;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class AssignmentLessonConfigRequest {
    @jakarta.validation.constraints.Pattern(regexp = "random|ascending|descending")
    private String sortOrder;
    public record Stage(@Min(1) @Max(3) int stage, @Min(30) @Max(3600) Integer timeLimitSeconds) {}

    @jakarta.validation.Valid @Size(min=1,max=3)
    private List<@NotNull Stage> stages;
    @Min(30)
    @Max(3600)
    private Integer timeLimitSeconds = 300;
    private GameDifficulty difficulty = GameDifficulty.EASY;
    @Size(min = 2, max = 8)
    private List<@NotNull @Min(-99) @Max(99) Integer> input;

    public AssignmentLessonConfigRequest(Integer timeLimitSeconds, GameDifficulty difficulty, List<Integer> input) {
        this.timeLimitSeconds = timeLimitSeconds == null ? 300 : timeLimitSeconds;
        this.difficulty = difficulty == null ? GameDifficulty.EASY : difficulty;
        this.input = input;
    }
}
