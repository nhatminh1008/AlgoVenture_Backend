package edu.algoventure.leaderboard;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class LeaderboardSource {
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;

    public record Player(
            String id, String name, String avatar, String avatarImage, long allTime, long weekly,
            long allTimeMs, long weeklyMs) {}

    private static final String QUERY =
            """
WITH stage_bests AS (
    -- Pick the fastest ranked attempt among the highest scores per stage and period.
    SELECT DISTINCT ON (user_id,lesson_id,stage,period.weekly)
        user_id,lesson_id,stage,period.weekly,time_score,active_ms
    FROM game_stage_scores
    CROSS JOIN (VALUES (false, TIMESTAMPTZ 'epoch'), (true, ?::timestamptz)) period(weekly, starts_at)
    WHERE ranked AND time_score > 0 AND earned_at >= period.starts_at %s
    ORDER BY user_id,lesson_id,stage,period.weekly,time_score DESC,active_ms NULLS LAST
), scores AS (
    -- A partial duration for legacy rows must not outrank a fully timed total.
    SELECT user_id,sum(time_score) FILTER (WHERE NOT weekly) AS all_time,
        sum(time_score) FILTER (WHERE weekly) AS weekly,
        CASE WHEN bool_and(active_ms IS NOT NULL) FILTER (WHERE NOT weekly)
             THEN sum(active_ms) FILTER (WHERE NOT weekly) END AS all_ms,
        CASE WHEN bool_and(active_ms IS NOT NULL) FILTER (WHERE weekly)
             THEN sum(active_ms) FILTER (WHERE weekly) END AS weekly_ms
    FROM stage_bests GROUP BY user_id
)
SELECT u.id,u.display_name,u.avatar,u.avatar_image,coalesce(s.all_time,0),coalesce(s.weekly,0),
       coalesce(s.all_ms,9223372036854775807),coalesce(s.weekly_ms,9223372036854775807)
FROM app_users u LEFT JOIN scores s ON s.user_id=u.id
WHERE u.role=2 AND u.status=0 AND u.game_id IS NOT NULL %s
""";

    public List<Player> all(Instant now) {
        return load(now, null);
    }

    public Player player(String id, Instant now) {
        return load(now, id).stream().findFirst().orElse(null);
    }

    private List<Player> load(Instant now, String id) {
        meters.counter(
                        "algoventure.leaderboard.source.queries",
                        "scope",
                        id == null ? "all" : "player")
                .increment();
        Object[] args =
                id == null
                        ? new Object[] {Timestamp.from(LeaderboardPeriod.start(now))}
                        : new Object[] {Timestamp.from(LeaderboardPeriod.start(now)), id, id};
        return jdbc.query(
                QUERY.formatted(id == null ? "" : "AND user_id=?", id == null ? "" : "AND u.id=?"),
                (rs, n) ->
                        new Player(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getLong(5),
                                rs.getLong(6),
                                rs.getLong(7),
                                rs.getLong(8)),
                args);
    }
}
