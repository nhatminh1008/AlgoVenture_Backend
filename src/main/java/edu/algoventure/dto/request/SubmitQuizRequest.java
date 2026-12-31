package edu.algoventure.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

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
public class SubmitQuizRequest {
    @NotNull
    private UUID clientAttemptId;
    @NotBlank
    @Size(max = 200)
    private String deviceId;
    @NotNull
    @Min(0)
    private Long revision;
    private boolean abandon;
    @NotNull
    @Size(max = 50)
    private List<@NotNull @Valid QuizAnswerRequest> answers;
}
