package edu.algoventure.dto.request;

import edu.algoventure.enums.QuizStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalTime;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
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
public class SaveQuizRequest {
    @NotBlank
    private String classId;
    @NotBlank
    @Size(max = 100)
    private String title;
    @NotNull
    @Size(max = 1000)
    private String description;
    @NotNull
    private QuizStatus status;
    private LocalDate due;
    private LocalTime dueTime;
    @Min(1)
    private Integer durationMinutes;
    @Min(1) @Max(100)
    private Integer maxAttempts;
    private Boolean allowRetake;
    private List<@NotBlank @Size(max = 36) String> recipientUserIds;
    private UUID publishRequestId;
    @NotNull
    @Size(max = 50)
    private List<@NotNull @Valid QuizQuestionRequest> questions;
    @NotNull
    @Size(max = 0, message = "Quiz không còn hỗ trợ đính kèm tài liệu.")
    private List<String> materialIds = List.of();
}
