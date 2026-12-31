package edu.algoventure.dto.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class BubbleEventRequest {
    @NotNull
    private UUID eventId;
    @Min(1)
    private int sequence;
    @NotNull
    @Pattern(regexp = "move|pause|resume|completed|abandoned|timed_out")
    private String kind;
    @NotNull
    private Instant occurredAt;
    @Min(0)
    @Max(LessonConfiguration.MAX_TIME_SECONDS * 1000)
    private int elapsedMs;
    private Integer itemId;
    private Integer targetIndex;
    @Pattern(regexp = "mouse|touch|pen|keyboard")
    private String inputMethod;
    @Pattern(regexp = "settings|hidden|leave|restart|harder|timeout")
    private String reason;
    private BubbleTrace.Snapshot before;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Min(0)
    @Max(1000)
    private Integer clientTimeScore;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Min(0)
    private Long rawElapsedSinceIssueMs;
}
