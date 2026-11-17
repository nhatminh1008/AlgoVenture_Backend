package edu.algoventure.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public final class ClassroomDeadline {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private ClassroomDeadline() {}

    public static Instant cutoff(LocalDate due) {
        return due == null ? null : due.plusDays(1).atStartOfDay(ZONE).toInstant();
    }

    public static boolean expired(LocalDate due, Instant now) {
        return due != null && !now.isBefore(cutoff(due));
    }
}
