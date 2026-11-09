package edu.algoventure.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.PortalDtos.*;

public final class AdminDtos {
  private AdminDtos() {}

  public record Config(
      @Min(10) @Max(86400) int timeLimit,
      @NotNull @Size(min = 3, max = 3) List<@NotNull @Min(1) Integer> starThresholds,
      boolean hintsAllowed,
      @NotNull @Size(max = 25) List<@NotBlank String> prerequisites) {}

  public record Algorithm(
      @NotBlank @Size(max = 100) String name,
      @NotNull @Pattern(regexp = "Easy|Medium|Hard") String difficulty,
      @NotNull @Pattern(regexp = "Draft|Published") String status,
      @NotNull @Valid Config config) {}

  public record Feature(@NotNull Boolean enabled) {}

  public record Settings(@NotBlank @Size(max = 100) String platformName, boolean maintenance) {}

  public record AssignInstructor(@NotBlank String instructorId) {}

  public record Enrollment(@NotBlank String userId) {}

  /** Public profile fields; role, status and password are deliberately excluded. */
  public record PersonalProfile(
      @NotBlank @Email @Size(max = 254) String email,
      @NotBlank @Size(max = 100) String name) {}
}
