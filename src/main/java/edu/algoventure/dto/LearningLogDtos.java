package edu.algoventure.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.model.BubbleTrace;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;

public final class LearningLogDtos {
  private LearningLogDtos() {}

  public record Event(@NotNull UUID eventId,@Min(1) int sequence,
      @NotNull @Pattern(regexp="move|pause|resume|completed|abandoned|timed_out") String kind,
      @NotNull Instant occurredAt,@Min(0) @Max(3600000) int elapsedMs,
      Integer itemId,Integer targetIndex,
      @Pattern(regexp="mouse|touch|pen|keyboard") String inputMethod,
      @Pattern(regexp="settings|hidden|leave|restart|harder|timeout") String reason,
      BubbleTrace.Snapshot before) {}

  public record Upload(@Min(1) @Max(1) int schemaVersion,
      @NotNull @Pattern(regexp="bubble-v1") String engineVersion,
      @NotNull @Pattern(regexp="bubble") String lessonId,
      @NotNull @Pattern(regexp="play") String mode,
      @NotNull @Pattern(regexp="map|classroom") String source,UUID assignmentId,
      @NotNull @Pattern(regexp="easy|medium|hard") String difficulty,
      @NotNull @Size(min=2,max=8) List<@NotNull @Min(-99) @Max(99) Integer> input,
      @NotNull Instant startedAt,@NotNull @Size(max=2000) List<@NotNull @Valid Event> events,
      @Pattern(regexp="supplementary") String activity,
      @Size(max=80) String exerciseId,UUID recommendationId) {}

  public record Header(int schemaVersion,String engineVersion,String lessonId,String mode,String source,
      UUID assignmentId,String difficulty,List<Integer> input,Instant startedAt,
      @JsonInclude(JsonInclude.Include.NON_NULL) String activity,
      @JsonInclude(JsonInclude.Include.NON_NULL) String exerciseId,
      @JsonInclude(JsonInclude.Include.NON_NULL) UUID recommendationId) {
    public Header(Upload v) { this(v.schemaVersion(),v.engineVersion(),v.lessonId(),v.mode(),v.source(),v.assignmentId(),v.difficulty(),v.input(),v.startedAt(),v.activity(),v.exerciseId(),v.recommendationId()); }
  }
}
