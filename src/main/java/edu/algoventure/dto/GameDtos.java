package edu.algoventure.dto;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

public final class GameDtos {
  private GameDtos() {}

  public record Profile(@NotBlank @Size(max=24) String name, @NotNull @Pattern(regexp="fox|buta") String avatar,
      @Size(max=500000) @Pattern(regexp="data:image/(jpeg|png|webp);base64,[A-Za-z0-9+/=]+") String avatarImage) {}

  public record Completion(@NotNull UUID clientAttemptId,@NotBlank String lessonId,@Min(1) @Max(3) int stage, String assignmentId) {}
}
