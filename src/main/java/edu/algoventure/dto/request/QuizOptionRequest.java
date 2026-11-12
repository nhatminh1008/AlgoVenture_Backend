package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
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
public class QuizOptionRequest {
    @NotBlank
    @Size(max = 100)
    private String id;
    @NotNull
    @Size(max = 500)
    private String text;
}
