package edu.algoventure.leaderboard;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

public final class LeaderboardPeriod {
    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private LeaderboardPeriod() {}

    public static Instant start(Instant now) {
        return now.atZone(ZONE)
                .toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay(ZONE)
                .toInstant();
    }

    public static String week(Instant now) {
        return start(now).atZone(ZONE).toLocalDate().toString();
    }
}
