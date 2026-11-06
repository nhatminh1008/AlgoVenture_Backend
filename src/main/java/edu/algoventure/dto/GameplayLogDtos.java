package edu.algoventure.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class GameplayLogDtos {
  private GameplayLogDtos() {}

  public record Event(@NotNull UUID eventId, @Min(1) int sequence,
      @NotNull @Pattern(regexp="action|pause|resume|completed|abandoned|timed_out") String kind,
      @NotNull Instant occurredAt, @Min(0) @Max(3600000) int elapsedMs,
      @Pattern(regexp="[a-z][a-z0-9_-]{0,39}") String action,
      @Size(max=12) Map<@Pattern(regexp="[a-zA-Z][a-zA-Z0-9_]{0,29}") String, @NotNull JsonNode> details) {}

  public record Upload(@Min(1) @Max(1) int schemaVersion,
      @NotNull @Pattern(regexp="gameplay-v1") String engineVersion,
      @NotNull @Pattern(regexp="[a-z][a-z0-9-]{0,49}") String lessonId,
      @NotNull @Pattern(regexp="play") String mode,
      @NotNull @Pattern(regexp="map|classroom") String source, UUID assignmentId,
      @NotNull @Pattern(regexp="easy|medium|hard") String difficulty,
      @Min(1) @Max(3) int stage, @NotNull Instant startedAt,
      @NotNull @Size(max=2000) List<@NotNull @Valid Event> events) {}
}
