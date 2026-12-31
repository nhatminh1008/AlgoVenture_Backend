package edu.algoventure.dto.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class GameplayEventRequest {
    @NotNull
    private UUID eventId;
    @Min(1)
    private int sequence;
    @NotNull
    @Pattern(regexp = "started|stage|stage_completed|action|pause|resume|completed|abandoned|timed_out")
    private String kind;
    @NotNull
    private Instant occurredAt;
    @Min(0)
    private int elapsedMs;
    @Pattern(regexp = "[a-z][a-z0-9_-]{0,39}")
    private String action;
    @Size(max = 12)
    private Map<@Pattern(regexp = "[a-zA-Z][a-zA-Z0-9_]{0,29}") String, @NotNull JsonNode> details;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer index;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer target;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Pattern(regexp = "accepted|rejected|undone")
    private String clientOutcome;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Size(max = 120)
    private String reason;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private JsonNode inputSnapshot;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Min(0)
    @Max(1000)
    private Integer clientTimeScore;
    // Elapsed since the board was issued, frozen at the final input before subtracting any outage.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Min(0)
    private Long rawElapsedSinceIssueMs;
}
