package edu.algoventure.service;

import edu.algoventure.enums.AttemptStatus;

/** Evidence for the whole attempt, stored on its terminal evaluation independently of action grades. */
public record AttemptOutcome(int schemaVersion, String status, boolean verified, String evidence) {
    public static AttemptOutcome reported(AttemptStatus status, String reason) {
        return new AttemptOutcome(1, status.value(), false,
                status == AttemptStatus.ABANDONED ? "reported_abandonment" : reason);
    }

    public static AttemptOutcome verified(AttemptStatus status) {
        return switch (status) {
            case COMPLETED -> new AttemptOutcome(1, status.value(), true, "issued_completion_replay");
            case TIMED_OUT -> new AttemptOutcome(1, status.value(), true, "issued_timeout_replay");
            default -> throw new IllegalArgumentException("Expected a pass or timeout");
        };
    }
}
