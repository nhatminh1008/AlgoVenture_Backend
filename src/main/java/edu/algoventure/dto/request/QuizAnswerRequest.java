package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
public class QuizAnswerRequest {
    @NotBlank
    @Size(max = 100)
    private String questionId;
    @Min(0)
    @Max(5)
    private Integer selectedIndex;
    @Size(max = 6)
    private List<@NotBlank @Size(max = 100) String> selectedOptionIds;
}
