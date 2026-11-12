package edu.algoventure.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class CompleteLessonRequest {
  @NotNull private UUID clientAttemptId;
  @NotBlank private String lessonId;
  @Min(1) @Max(3) private int stage;
  private String assignmentId;
}
