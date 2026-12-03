package edu.algoventure.dto.response;

import java.time.OffsetDateTime;

/** Public availability metadata; administrator identity is deliberately excluded. */
public record MaintenanceState(boolean enabled, String reason, OffsetDateTime startedAt,
                               OffsetDateTime estimatedEndAt, OffsetDateTime updatedAt) {
}
