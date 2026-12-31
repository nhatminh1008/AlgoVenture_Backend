package edu.algoventure.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

public final class ClassroomDeadline {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /** PostgreSQL form shared by access, expiry and maintenance reports (a = assignment, r = right). */
    public static final String GAME_CUTOFF_SQL = """
            greatest(r.deadline, (case when a.due_time is null then cast(a.due+1 as timestamp) else a.due+a.due_time end)
                     at time zone 'Asia/Ho_Chi_Minh')
            """;

    private ClassroomDeadline() {}

    public static Instant cutoff(LocalDate due) {
        return cutoff(due, null);
    }

    public static Instant cutoff(LocalDate due, LocalTime time) {
        if (due == null) return null;
        return time == null ? due.plusDays(1).atStartOfDay(ZONE).toInstant() : due.atTime(time).atZone(ZONE).toInstant();
    }

    public static String formatCutoff(String due, LocalTime time) {
        return due == null || due.isEmpty() ? "" : cutoff(LocalDate.parse(due), time).toString();
    }

    public static boolean expired(LocalDate due, LocalTime time, Instant now) {
        return due != null && !now.isBefore(cutoff(due, time));
    }

    public static boolean expired(LocalDate due, Instant now) {
        return expired(due, null, now);
    }
}
