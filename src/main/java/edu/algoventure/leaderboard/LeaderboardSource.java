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
            String id, String name, String avatar, String avatarImage, long allTime, long weekly) {}

    private static final String QUERY =
            """
WITH earned AS MATERIALIZED (
    SELECT user_id,lesson_id,
      CASE WHEN lesson_id LIKE 'linked-%%' THEN max(completed_at) ELSE min(completed_at) END AS completed_at
    FROM completion_records
    WHERE assignment_id IS NULL AND award_recorded %s
      AND (lesson_id NOT LIKE 'linked-%%' OR stage IN (1,2,3))
    GROUP BY user_id,lesson_id
    HAVING lesson_id NOT LIKE 'linked-%%' OR count(DISTINCT stage)=3
), scores AS MATERIALIZED (
    SELECT user_id, 100*count(*) FILTER (WHERE completed_at >= TIMESTAMPTZ 'epoch') AS all_time,
        100*count(*) FILTER (WHERE completed_at >= ?) AS weekly
    FROM earned GROUP BY user_id
)
SELECT u.id,u.display_name,u.avatar,u.avatar_image,coalesce(s.all_time,0),coalesce(s.weekly,0)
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
                        : new Object[] {id, Timestamp.from(LeaderboardPeriod.start(now)), id};
        return jdbc.query(
                QUERY.formatted(id == null ? "" : "AND user_id=?", id == null ? "" : "AND u.id=?"),
                (rs, n) ->
                        new Player(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getLong(5),
                                rs.getLong(6)),
                args);
    }
}
