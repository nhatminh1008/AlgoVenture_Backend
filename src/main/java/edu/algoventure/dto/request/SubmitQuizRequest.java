package edu.algoventure.dto.request;

import jakarta.validation.Valid;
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
    @NotNull
    @Size(max = 50)
    private List<@NotNull @Valid QuizAnswerRequest> answers;
}
