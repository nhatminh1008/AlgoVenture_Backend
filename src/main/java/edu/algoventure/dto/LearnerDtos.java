package edu.algoventure.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

public final class LearnerDtos {
  private LearnerDtos() {}

  public record Join(@NotBlank @Pattern(regexp="[A-Za-z0-9]{8}") String code) {}

  public record Answer(@NotBlank String questionId, @Min(0) @Max(5) Integer selectedIndex) {}

  public record Submit(@NotNull UUID clientAttemptId,@NotNull @Size(max=50) List<@NotNull @Valid Answer> answers) {}
}
