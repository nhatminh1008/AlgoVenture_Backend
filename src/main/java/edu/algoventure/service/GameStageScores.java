package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.model.GameChallenge;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class GameStageScores {
    private static final Set<String> CONTROLS = Set.of("round_control", "remove_control", "undo_control",
            "non_decision_action", "repeated_read_control");
    private final JdbcTemplate jdbc;

    public void record(GameChallenge challenge, int stage, Integer limit, long activeMs, long totalActiveMs,
                       int moves, int mistakes, boolean terminal, Instant receivedAt) {
        int points = verifiedScore(challenge.getIssuedAt(), receivedAt, limit, activeMs, totalActiveMs, mistakes);
        if (points < 0) return;
        store(challenge.getUserId(), challenge.getId(), challenge.getLessonId(), stage, points,
                moves, mistakes, terminal, challenge.getAssignmentId() == null, receivedAt);
    }

    static int verifiedScore(Instant issuedAt, Instant receivedAt, Integer limit, long activeMs, long totalActiveMs, int mistakes) {
        if (limit == null || limit <= 0 || issuedAt == null || receivedAt.isBefore(issuedAt)) return -1;
        long wallMs = Duration.between(issuedAt, receivedAt).toMillis();
        if (activeMs < 0 || totalActiveMs > wallMs + 1000) return -1;
        return LessonTiming.score(activeMs, limit, mistakes);
    }

    void store(String user, String attempt, String lesson, int stage, int points, int moves, int mistakes,
               boolean terminal, boolean ranked, Instant receivedAt) {
        jdbc.update("""
                INSERT INTO game_stage_scores
                    (user_id, client_attempt_id, lesson_id, stage, time_score, stars, valid_moves, verified_errors,
                     terminal, ranked, earned_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, client_attempt_id, stage) DO NOTHING
                """, user, attempt, lesson, stage, points,
                LessonTiming.starsForScore(points), moves, mistakes, terminal, ranked,
                receivedAt.atOffset(ZoneOffset.UTC));
    }

    public Optional<LessonAttemptScore> terminal(String user, String attempt) {
        return jdbc.query("""
                SELECT valid_moves, verified_errors, time_score, stars
                FROM game_stage_scores WHERE user_id = ? AND client_attempt_id = ? AND terminal
                """, (row, index) -> new LessonAttemptScore(attempt, null, Math.min(128, row.getInt("valid_moves")),
                row.getInt("verified_errors"), row.getInt("time_score"), row.getInt("stars"), row.getInt("time_score")),
                user, attempt).stream().findFirst();
    }

    public Map<String, Long> leaderboard(Instant since) {
        return jdbc.query("""
                SELECT user_id, SUM(best) FROM (
                    SELECT user_id, lesson_id, stage, MAX(time_score) AS best
                    FROM game_stage_scores WHERE ranked AND earned_at >= ?
                    GROUP BY user_id, lesson_id, stage
                ) stage_bests GROUP BY user_id
                """, rows -> {
            var scores = new HashMap<String, Long>();
            while (rows.next()) scores.put(rows.getString(1), rows.getLong(2));
            return scores;
        }, OffsetDateTime.ofInstant(since, ZoneOffset.UTC));
    }

    public record Stage(int number, int limitSeconds, long activeMs, long totalActiveMs, int moves, int mistakes,
                        boolean terminal, int eventIndex) {}

    // Uploads replay the whole immutable prefix. Only newly received boundaries may earn a row.
    public static class Replay {
        private final int difficultyStage;
        private final int limitSeconds;
        private final JsonNode stageTimeLimits;
        private final List<Stage> cleared = new ArrayList<>();
        private long startedAt, finishedAt;
        private int moves, mistakes;
        private boolean valid, stageCleared;

        public Replay(GameDifficulty difficulty, int limitSeconds, JsonNode issuedInput) {
            difficultyStage = difficulty.ordinal() + 1;
            this.limitSeconds = limitSeconds;
            stageTimeLimits = issuedInput.path("stageTimeLimits");
        }

        public void accept(String kind, Map<String, Object> grade, long activeMs, int elapsedMs, int index, boolean paused) {
            switch (kind) {
                case "started" -> valid = index == 0;
                case "action" -> {
                    if (stageCleared) valid = false;
                    if (Boolean.TRUE.equals(grade.get("serverVerified")) && Boolean.TRUE.equals(grade.get("inputVerified"))) {
                        if (Boolean.TRUE.equals(grade.get("correct"))) moves++;
                        else mistakes++;
                    } else if (!CONTROLS.contains(grade.get("reason"))) valid = false;
                }
                case "stage_completed", "stage", "completed" -> {
                    if (!valid || paused) return;
                    boolean terminal = "completed".equals(kind);
                    if ("stage".equals(kind) && !grade.containsKey("clearedStage")) {
                        valid = false;
                        return;
                    }
                    if (activeMs < startedAt || activeMs > (long) elapsedMs + 1000
                            || stageCleared && activeMs != finishedAt) {
                        valid = false;
                        return;
                    }
                    if (!stageCleared && grade.get("clearedStage") instanceof Integer number) {
                        int stage = number == 0 ? difficultyStage : number;
                        int limit = stageTimeLimits.path(stage - 1).asInt(limitSeconds);
                        long duration = activeMs - startedAt;
                        if (LessonTiming.score(duration, limit, mistakes) < 0) {
                            valid = false;
                            return;
                        }
                        cleared.add(new Stage(stage, limit, duration, activeMs, moves, mistakes, terminal, index));
                        finishedAt = activeMs;
                        stageCleared = true;
                    }
                    if ("stage".equals(kind)) {
                        startedAt = activeMs;
                        moves = mistakes = 0;
                        stageCleared = false;
                    }
                }
                default -> { }
            }
        }

        public List<Stage> cleared() {
            return cleared;
        }
    }
}
