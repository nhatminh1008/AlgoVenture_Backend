package edu.algoventure.leaderboard;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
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

    public record Standing(
            String id, String name, String avatar, String avatarImage, long score, int rank) {}

    static final int PAGE_SIZE = 100;

    // Rank only IDs and scores. Load profile images after selecting the page and the caller.
    private static final String STANDINGS =
            """
WITH stage_bests AS (
    SELECT user_id, lesson_id, stage, max(time_score) AS best
    FROM game_stage_scores
    WHERE ranked AND earned_at >= ?
    GROUP BY user_id, lesson_id, stage
), scores AS (
    SELECT user_id, sum(best) AS score FROM stage_bests GROUP BY user_id
), ranked_players AS (
    SELECT u.id, coalesce(s.score, 0) AS score,
           row_number() OVER (ORDER BY coalesce(s.score, 0) DESC, u.id COLLATE "C") AS position
    FROM app_users u LEFT JOIN scores s ON s.user_id = u.id
    WHERE u.role = 2 AND u.status = 0 AND u.game_id IS NOT NULL
), selected AS MATERIALIZED (
    SELECT id, score, position FROM ranked_players WHERE position <= ? OR id = ?
)
SELECT s.id, u.display_name, u.avatar, u.avatar_image, s.score, s.position
FROM selected s JOIN app_users u ON u.id = s.id ORDER BY s.position
""";

    public List<Standing> standings(String user, String period, Instant now) {
        meters.counter("algoventure.leaderboard.source.queries", "scope", "standings").increment();
        var start = "weekly".equals(period) ? LeaderboardPeriod.start(now) : Instant.EPOCH;
        return jdbc.query(
                STANDINGS,
                (rs, n) ->
                        new Standing(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getLong(5),
                                rs.getInt(6)),
                Timestamp.from(start),
                PAGE_SIZE,
                user);
    }

    private static final String QUERY =
            """
WITH stage_bests AS MATERIALIZED (
    SELECT user_id,lesson_id,stage,
        max(time_score) FILTER (WHERE earned_at >= TIMESTAMPTZ 'epoch') AS all_time,
        max(time_score) FILTER (WHERE earned_at >= ?) AS weekly
    FROM game_stage_scores WHERE ranked %s
    GROUP BY user_id,lesson_id,stage
), scores AS MATERIALIZED (
    SELECT user_id,sum(all_time) AS all_time,sum(weekly) AS weekly
    FROM stage_bests GROUP BY user_id
)
SELECT u.id,u.display_name,u.avatar,u.avatar_image,coalesce(s.all_time,0),coalesce(s.weekly,0)
FROM app_users u LEFT JOIN scores s ON s.user_id=u.id
WHERE u.role=2 AND u.status=0 AND u.game_id IS NOT NULL %s
""";

    public List<Player> all(Instant now) {
        return load(now, null);
    }

    public Player player(String id, Instant now) {
        return load(now, List.of(id)).stream().findFirst().orElse(null);
    }

    List<Player> load(Instant now, List<String> ids) {
        meters.counter("algoventure.leaderboard.source.queries", "scope", ids == null ? "all" : "player").increment();
        var start = Timestamp.from(LeaderboardPeriod.start(now));
        Object[] args = ids == null ? new Object[] {start} :
                new Object[] {start, new SqlArrayValue("varchar", ids.toArray()), new SqlArrayValue("varchar", ids.toArray())};
        return jdbc.query(
                QUERY.formatted(ids == null ? "" : "AND user_id=any(?)", ids == null ? "" : "AND u.id=any(?)"),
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
