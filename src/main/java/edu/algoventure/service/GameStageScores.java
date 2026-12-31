package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AttemptStatus;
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
        if (limit == null || limit <= 0 || activeMs < 0 || !withinIssuedTime(issuedAt, receivedAt, totalActiveMs)) return -1;
        return LessonTiming.score(activeMs, limit, mistakes);
    }

    public static boolean withinIssuedTime(Instant issuedAt, Instant receivedAt, long activeMs) {
        return issuedAt != null && receivedAt != null && !receivedAt.isBefore(issuedAt) && activeMs >= 0
                && activeMs <= Duration.between(issuedAt, receivedAt).toMillis() + 1000;
    }

    /**
     * The log wall clock includes time spent in the background. Only server pauses may
     * reduce it. On a restored board the log may already include that deduction, so
     * never subtract it from the reported active time a second time. Do not charge
     * upload latency as play. Leave malformed clocks to the existing validation.
     */
    public static long classroomElapsed(long activeMs, int elapsedMs, Instant issuedAt,
                                        Instant receivedAt, Instant effectiveAt) {
        if (activeMs < 0 || activeMs > (long) elapsedMs + 1000
                || !withinIssuedTime(issuedAt, receivedAt, activeMs)) return activeMs;
        long paused = Duration.between(effectiveAt, receivedAt).toMillis();
        long wall = Duration.between(issuedAt, receivedAt).toMillis();
        long minimum = Math.max(0, Math.min(elapsedMs, wall) - paused);
        // A missed maintenance poll can also leave the client charging the entire
        // interruption. The one second transport tolerance is never an extra charge.
        if (activeMs > wall - paused + 1000) return minimum;
        return Math.max(minimum, activeMs);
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

    public Map<String, Map<Integer, Integer>> mapBestStars(String userId, String lessonId) {
        return jdbc.query("""
                SELECT lesson_id, stage, difficulty, MAX(stars) AS best FROM (
                    SELECT s.lesson_id, s.stage, NULL::text AS difficulty, s.stars
                    FROM game_stage_scores s
                    JOIN learning_attempts a USING (user_id, client_attempt_id)
                    WHERE s.user_id = ? AND s.lesson_id = COALESCE(?, s.lesson_id) AND s.ranked
                        AND a.metadata::jsonb @> '{"source":"map","mode":"play"}'
                        AND a.metadata::jsonb->>'assignmentId' IS NULL AND a.metadata::jsonb->>'activity' IS NULL
                        AND NOT (a.metadata::jsonb @> '{"guestImported":true}')
                    UNION ALL
                    SELECT r.lesson_id, r.stage, g.difficulty, r.stars
                    FROM accepted_attempts r
                    JOIN game_challenges g ON g.id = r.client_attempt_id AND g.user_id = r.user_id AND g.lesson_id = r.lesson_id
                    LEFT JOIN learning_attempts a ON a.user_id = r.user_id AND a.client_attempt_id = r.client_attempt_id
                    WHERE r.user_id = ? AND r.lesson_id = COALESCE(?, r.lesson_id) AND r.receipt_recorded
                        AND r.assignment_id IS NULL AND g.assignment_id IS NULL AND r.stars > 0
                        AND (a.client_attempt_id IS NULL OR (a.metadata::jsonb @> '{"source":"map","mode":"play"}'
                            AND a.metadata::jsonb->>'assignmentId' IS NULL AND a.metadata::jsonb->>'activity' IS NULL
                            AND NOT (a.metadata::jsonb @> '{"guestImported":true}')))
                ) scores GROUP BY lesson_id, stage, difficulty
                """, rows -> {
            var best = new HashMap<String, Map<Integer, Integer>>();
            while (rows.next()) {
                String lesson = rows.getString("lesson_id");
                String difficulty = rows.getString("difficulty");
                int stage = rows.getInt("stage");
                if (CollectionTrace.singleOperation(lesson)) stage = 1;
                else if (difficulty != null && LessonConfiguration.hasDifficultyPresets(lesson))
                    stage = GameDifficulty.fromValue(difficulty).ordinal() + 1;
                best.computeIfAbsent(lesson, ignored -> new HashMap<>()).merge(stage, rows.getInt("best"), Math::max);
            }
            return best;
        }, userId, lessonId, userId, lessonId);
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
        private final boolean classroom;
        private final List<Stage> cleared = new ArrayList<>();
        private long startedAt, finishedAt;
        private long pauseStarted, pausedMs, stageStartedUnpausedMs;
        private int currentStage;
        private boolean outcomeBoundariesValid = true;
        private int moves, mistakes;
        private boolean valid, stageCleared;

        public Replay(GameDifficulty difficulty, int limitSeconds, JsonNode issuedInput) {
            this(difficulty, limitSeconds, issuedInput, false);
        }

        public Replay(GameDifficulty difficulty, int limitSeconds, JsonNode issuedInput, boolean classroom) {
            this.classroom = classroom;
            difficultyStage = difficulty.ordinal() + 1;
            this.limitSeconds = limitSeconds;
            stageTimeLimits = issuedInput.path("stageTimeLimits");
            currentStage = issuedInput.path("mapStage").asInt(1);
        }

        public void accept(String kind, Map<String, Object> grade, long activeMs, int elapsedMs, int index, boolean paused) {
            switch (kind) {
                case "started" -> {
                    valid = index == 0;
                    stageStartedUnpausedMs = elapsedMs;
                }
                case "pause" -> pauseStarted = elapsedMs;
                case "resume" -> {
                    if (!classroom) pausedMs += elapsedMs - pauseStarted;
                }
                case "action" -> {
                    if (stageCleared) valid = false;
                    if (Boolean.TRUE.equals(grade.get("serverVerified")) && Boolean.TRUE.equals(grade.get("inputVerified"))) {
                        if (!Boolean.TRUE.equals(grade.get("correct"))) mistakes++;
                        else if (!Boolean.FALSE.equals(grade.get("countsAsMove"))) moves++;
                    } else if (!CONTROLS.contains(grade.get("reason"))) valid = false;
                }
                case "stage_completed", "stage", "completed" -> {
                    if (!"completed".equals(kind))
                        outcomeBoundariesValid &= !paused && grade.get("clearedStage") instanceof Integer number
                                && number == currentStage && number < 3 && validClock(activeMs, elapsedMs)
                                && (!stageCleared || "stage".equals(kind) && activeMs == finishedAt)
                                && LessonTiming.score(activeMs - startedAt, currentLimit(), mistakes) >= 0;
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
                        currentStage++;
                        stageStartedUnpausedMs = (long) elapsedMs - pausedMs;
                        moves = mistakes = 0;
                        stageCleared = false;
                    }
                }
                default -> { }
            }
        }

        private int currentLimit() {
            return stageTimeLimits.isArray() ? stageTimeLimits.path(currentStage - 1).asInt(0) : limitSeconds;
        }

        private boolean validClock(long activeMs, int elapsedMs) {
            long unpausedElapsed = (long) elapsedMs - pausedMs;
            return currentLimit() > 0 && activeMs >= startedAt && activeMs <= unpausedElapsed + 1000
                    && activeMs - startedAt <= unpausedElapsed - stageStartedUnpausedMs + 1000;
        }

        /** Called before accepting the terminal, while the counters still describe the current stage. */
        public AttemptOutcome terminalOutcome(AttemptStatus status, Integer timingVersion, boolean matchesGoal,
                boolean paused, long activeMs, int elapsedMs, Instant issuedAt, Instant receivedAt) {
            if (status == AttemptStatus.ABANDONED) return AttemptOutcome.reported(status, "reported_abandonment");
            if (!Integer.valueOf(1).equals(timingVersion)) return AttemptOutcome.reported(status, "unknown_timing_rules");
            if (!valid || !outcomeBoundariesValid || stageCleared || paused || !matchesGoal)
                return AttemptOutcome.reported(status, "unverified_game_state");
            if (!validClock(activeMs, elapsedMs) || !withinIssuedTime(issuedAt, receivedAt, activeMs))
                return AttemptOutcome.reported(status, "unverified_clock");
            boolean expired = LessonTiming.score(activeMs - startedAt, currentLimit(), mistakes) < 0;
            return expired == (status == AttemptStatus.TIMED_OUT) ? AttemptOutcome.verified(status)
                    : AttemptOutcome.reported(status, "clock_outcome_mismatch");
        }

        public List<Stage> cleared() {
            return cleared;
        }
    }
}
