package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record InsertionScoringVersion(Long version, String formula, int pointsPerStep, int penaltyPerError,
                                      List<Integer> starThresholds, OffsetDateTime updatedAt, String updatedBy) {
    public Snapshot snapshot() {
        return new Snapshot(version, formula, pointsPerStep, penaltyPerError, starThresholds);
    }

    public record Snapshot(long version, String formula, int pointsPerStep, int penaltyPerError,
                           List<Integer> starThresholds) {
    }
}
