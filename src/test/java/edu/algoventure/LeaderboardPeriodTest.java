package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.leaderboard.LeaderboardPeriod;

import org.junit.jupiter.api.Test;

import java.time.Instant;

class LeaderboardPeriodTest {
    @Test
    void mondayStartsAtSunday1700UtcRegardlessOfServerZone() {
        assertEquals(
                Instant.parse("2026-11-15T17:00:00Z"),
                LeaderboardPeriod.start(Instant.parse("2026-11-15T17:00:00Z")));
        assertEquals(
                Instant.parse("2026-11-08T17:00:00Z"),
                LeaderboardPeriod.start(Instant.parse("2026-11-15T16:59:59Z")));
    }

    @Test
    void weekKeyAcrossYearUsesLocalMondayDate() {
        assertEquals("2025-12-29", LeaderboardPeriod.week(Instant.parse("2026-01-01T00:00:00Z")));
    }
}
