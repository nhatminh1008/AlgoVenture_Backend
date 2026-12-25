package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import edu.algoventure.domain.game.InsertionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.OfficialLessonResult;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.service.impl.GameplayObservationEvaluator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Finalizes scores from a verified upload before a completion is claimed. */
@Component
@RequiredArgsConstructor
public class PendingAttemptGrading {
    private static final Set<String> CONTROLS = Set.of("round_control", "remove_control", "undo_control",
            "non_decision_action", "repeated_read_control");

    private final ObjectMapper json;
    private final GameStageScores stageScores;

    public record Issued(String user, String id, String lesson, String assignment, GameDifficulty difficulty,
                         Integer limit, Instant issuedAt, JsonNode input, JsonNode config) {
        public Issued(GameChallenge row, JsonNode input, JsonNode config) {
            this(row.getUserId(), row.getId(), row.getLessonId(), row.getAssignmentId(),
                    GameDifficulty.fromValue(row.getDifficulty()), row.getTimeLimitSeconds(), row.getIssuedAt(),
                    input, config);
        }
    }

    public record Event(JsonNode raw, JsonNode grade, Instant receivedAt) {
        boolean verifiedCompletion() {
            var outcome = grade.path("attemptOutcome");
            return "completed".equals(kind()) && "completed".equals(outcome.path("status").asText())
                    && BooleanNode.TRUE.equals(outcome.path("verified"));
        }

        String kind() {
            return raw.path("kind").asText();
        }
    }

    /**
     * Current Insertion Sort uses the shared clock and independently checks each drop and undo.
     * Older score scales are kept separately so they cannot contribute to the stage leaderboard.
     */
    public LessonAttemptScore finalizeUpload(Issued issued, JsonNode metadata, List<Event> events) {
        if (issued.issuedAt() == null || events.size() < 2 || !"completed".equals(events.getLast().kind())
                || !matches(issued, metadata)) return null;
        if ("insertion".equals(issued.lesson())) return finalizeInsertion(issued, metadata, events);
        if (!OfficialLessonResult.supports(issued.lesson()) || issued.config() == null
                || issued.input().path("stageTimeLimits").isArray()
                || TreeTraversalTrace.usesManualActions(issued.input())
                || events.getLast().raw().hasNonNull("clientTimeScore")) return null;
        return legacyGrade(issued, metadata, events);
    }

    /** Restores stage scores from logs uploaded before stage scoring was available. */
    public void restoreStageScores(Issued issued, JsonNode metadata, List<Event> events,
                                   GameplayObservationEvaluator evaluator) {
        if (issued.limit() == null || issued.limit() <= 0 || events.size() < 2
                || !matches(issued, metadata) || "insertion".equals(issued.lesson())) return;
        var terminal = events.getLast();
        if (!"completed".equals(terminal.kind()) || (!terminal.raw().hasNonNull("clientTimeScore")
                && !issued.input().path("stageTimeLimits").isArray())) return;
        if ("bubble".equals(issued.lesson())) {
            restoreBubbleStage(issued, metadata, events);
            return;
        }
        int stage = metadata.path("stage").asInt();
        if (stage < 1 || stage > 3) return;
        var session = evaluator.start(issued.lesson(), stage, issued.input(), true);
        var snapshot = metadata.get("inputSnapshot");
        session.checkReportedInput(snapshot == null || snapshot.isNull() ? null : snapshot);
        var replay = new GameStageScores.Replay(issued.difficulty(), issued.limit(), issued.input());
        boolean paused = false;
        for (int i = 0; i < events.size(); i++) {
            var raw = events.get(i).raw();
            GameplayEventRequest event;
            try {
                event = json.convertValue(raw, GameplayEventRequest.class);
            } catch (IllegalArgumentException incompatibleLog) {
                return;
            }
            if (event.getSequence() != i + 1) return;
            if ("pause".equals(event.getKind())) paused = true;
            if ("resume".equals(event.getKind())) paused = false;
            var active = raw.path("details").path("activePlayMs");
            replay.accept(event.getKind(), session.evaluate(event),
                    active.isIntegralNumber() && active.canConvertToInt() ? active.intValue() : -1,
                    event.getElapsedMs(), i, paused);
        }
        for (var cleared : replay.cleared()) {
            var receivedAt = events.get(cleared.eventIndex()).receivedAt();
            int points = GameStageScores.verifiedScore(issued.issuedAt(), receivedAt, cleared.limitSeconds(),
                    cleared.activeMs(), cleared.totalActiveMs(), cleared.mistakes());
            if (points < 0) break;
            stageScores.store(issued.user(), issued.id(), issued.lesson(), cleared.number(), points, cleared.activeMs(), cleared.moves(),
                    cleared.mistakes(), cleared.terminal(),
                    issued.assignment() == null && (!cleared.terminal() || terminal.verifiedCompletion()), receivedAt);
        }
    }

    private void restoreBubbleStage(Issued issued, JsonNode metadata, List<Event> events) {
        if (metadata.path("timingRulesVersion").asInt() != 1 || metadata.path("guestImported").asBoolean()
                || !json.valueToTree(SortOrder.values(issued.input())).equals(metadata.path("input"))
                || !SortOrder.issued(issued.input()).equals(SortOrder.issued(metadata))) return;
        int moves = 0, mistakes = 0;
        boolean paused = false;
        for (var event : events) {
            switch (event.kind()) {
                case "pause" -> paused = true;
                case "resume" -> paused = false;
                case "move" -> {
                    if (paused || !event.grade().path("serverVerified").asBoolean()
                            || !event.grade().path("inputVerified").asBoolean()) return;
                    if (event.grade().path("correct").asBoolean()) moves++;
                    else mistakes++;
                }
                default -> { }
            }
        }
        var terminal = events.getLast();
        var elapsed = terminal.raw().path("elapsedMs");
        if (paused || moves == 0 || !elapsed.isIntegralNumber() || !elapsed.canConvertToInt()) return;
        int points = GameStageScores.verifiedScore(issued.issuedAt(), terminal.receivedAt(), issued.limit(),
                elapsed.intValue(), elapsed.intValue(), mistakes);
        if (points >= 0)
            stageScores.store(issued.user(), issued.id(), issued.lesson(), issued.difficulty().ordinal() + 1,
                    points, elapsed.intValue(), moves, mistakes, true, issued.assignment() == null && terminal.verifiedCompletion(), terminal.receivedAt());
    }

    private boolean matches(Issued issued, JsonNode metadata) {
        String source = issued.assignment() == null ? PracticeSource.MAP.value() : PracticeSource.CLASSROOM.value();
        if (!source.equals(metadata.path("source").asText())
                || !Objects.equals(issued.assignment(), metadata.path("assignmentId").asText(null))
                || !issued.difficulty().value().equals(metadata.path("difficulty").asText())
                || !"play".equals(metadata.path("mode").asText()) || metadata.hasNonNull("activity")) return false;
        if ("bubble".equals(issued.lesson())) return "bubble-v1".equals(metadata.path("engineVersion").asText());
        return "gameplay-v1".equals(metadata.path("engineVersion").asText())
                && issued.id().equals(metadata.path("serverChallengeId").asText());
    }

    private LessonAttemptScore finalizeInsertion(Issued issued, JsonNode metadata, List<Event> events) {
        var input = issued.input().path("input");
        var terminal = events.getLast();
        var started = events.getFirst().raw().path("inputSnapshot");
        var snapshot = metadata.path("inputSnapshot");
        String order = SortOrder.issued(issued.input());
        if (issued.limit() == null || metadata.path("stage").asInt() != 1
                || !input.equals(snapshot.path("input")) || !order.equals(SortOrder.issued(snapshot))
                || started.isObject() && (!input.equals(started.path("input")) || !order.equals(SortOrder.issued(started))))
            return null;
        var moves = InsertionTrace.replay(SortOrder.normalize(SortOrder.values(issued.input()), order),
                events.stream().map(event -> json.convertValue(event.raw(), GameplayEventRequest.class)).toList()).orElse(null);
        if (moves == null) return null;
        long wallMs = Duration.between(issued.issuedAt(), terminal.receivedAt()).toMillis();
        var active = terminal.raw().path("details").path("activePlayMs");
        var version = issued.input().path("scoring");
        boolean current = terminal.raw().hasNonNull("clientTimeScore");
        if (active.isIntegralNumber()) {
            if (!active.canConvertToInt()) return null;
            long ms = active.intValue();
            if (wallMs < 0 || ms < 0 || ms > wallMs + 1000 || ms > terminal.raw().path("elapsedMs").asLong() + 1000)
                return null;
            if (!current) {
                if (!InsertionScoringConfigurations.FORMULA.equals(version.path("formula").asText())) return null;
                int points = Math.max(0, moves.validMoves() * 100 - moves.verifiedErrors() * 25);
                int stars = LessonTiming.stars(ms, issued.limit() * 1000L, moves.verifiedErrors());
                return new LessonAttemptScore(issued.id(), null, moves.validMoves(), moves.verifiedErrors(), points, stars);
            }
            int points = LessonTiming.score(ms, issued.limit(), moves.verifiedErrors());
            if (points >= 0) {
                stageScores.store(issued.user(), issued.id(), issued.lesson(), issued.difficulty().ordinal() + 1,
                        points, ms, moves.validMoves(), moves.verifiedErrors(), true,
                        issued.assignment() == null && terminal.verifiedCompletion(), terminal.receivedAt());
            }
            return null;
        }
        if (!active.isMissingNode() || current || wallMs < 0 || wallMs > issued.limit() * 1000L
                || !InsertionScoringConfigurations.FORMULA.equals(version.path("formula").asText())) return null;
        int points = Math.max(0, moves.validMoves() * version.path("pointsPerStep").asInt()
                - moves.verifiedErrors() * version.path("penaltyPerError").asInt());
        int stars = 0;
        for (var threshold : version.path("starThresholds")) {
            if (points >= threshold.asInt()) stars++;
        }
        return new LessonAttemptScore(issued.id(), version.path("version").asLong(), moves.validMoves(),
                moves.verifiedErrors(), points, stars);
    }

    private LessonAttemptScore legacyGrade(Issued issued, JsonNode metadata, List<Event> events) {
        String lesson = issued.lesson();
        boolean bubble = "bubble".equals(lesson);
        var terminal = events.getLast();
        if (!bubble && (!"started".equals(events.getFirst().kind()) || !terminal.grade().path(MatrixTrace.supports(lesson)
                ? "matrixCompletionVerified" : "completionVerified").asBoolean())) return null;
        int limit = issued.limit() == null ? LessonConfiguration.from(issued.config())
                .timeLimitFor(issued.difficulty().value()) : issued.limit();
        boolean course = MatrixTrace.supports(lesson) || TreeWorkTrace.supports(lesson) || TreeTraversalTrace.supports(lesson);
        boolean placement = (lesson.equals("stack-mixed") || lesson.equals("queue-mixed"))
                && (issued.input().hasNonNull("goal") || issued.input().hasNonNull("sortOrder"));
        var proof = new ArrayList<GameplayActionRequest>();
        Instant pausedAt = null;
        long pausedMs = 0;
        Long stageStart = null;
        int mistakes = 0, roundMistakes = 0;
        for (var event : events) {
            var raw = event.raw();
            var grade = event.grade();
            switch (event.kind()) {
                case "pause" -> pausedAt = event.receivedAt();
                case "resume" -> {
                    if (pausedAt == null) return null;
                    pausedMs += Duration.between(pausedAt, event.receivedAt()).toMillis();
                    pausedAt = null;
                }
                case "stage" -> {
                    roundMistakes = 0;
                    if (course) {
                        var boundary = raw.path("details").path("activePlayMs");
                        if (boundary.isMissingNode()) {
                            if (stageStart != null) return null;
                        } else {
                            long elapsed = boundary.asLong(-1);
                            if (!boundary.isIntegralNumber() || elapsed < (stageStart == null ? 0 : stageStart)
                                    || elapsed > raw.path("elapsedMs").asLong() + 1000) return null;
                            stageStart = elapsed;
                        }
                    }
                }
                case "action", "move" -> {
                    String action = raw.path("action").asText();
                    int index = raw.path("index").asInt(raw.path("details").path("index").asInt(-1));
                    String reason = grade.path("reason").asText();
                    if (grade.path("serverVerified").asBoolean() && grade.path("inputVerified").asBoolean()) {
                        if (!grade.path("correct").asBoolean()) {
                            mistakes++;
                            roundMistakes++;
                        } else if (grade.path("countsAsMove").asBoolean(true) && (!placement || !"check".equals(action))) {
                            proof.add(new GameplayActionRequest(action, index));
                        }
                    } else if (!CONTROLS.contains(reason)) {
                        return null;
                    } else if ("undo_control".equals(reason)) {
                        if (!hasUndoGesture(lesson, raw)) return null;
                        for (int i = proof.size() - 1; i >= 0; i--) {
                            if (proof.get(i).index() == index) {
                                proof.remove(i);
                                break;
                            }
                        }
                    } else if ("round_control".equals(reason) || "remove_control".equals(reason)) {
                        proof.add(new GameplayActionRequest(action, index));
                    }
                }
                default -> { }
            }
        }
        long wallMs = Duration.between(issued.issuedAt(), terminal.receivedAt()).toMillis();
        var reported = bubble && metadata.path("timingRulesVersion").asInt() == 1
                ? terminal.raw().path("elapsedMs") : terminal.raw().path("details").path("activePlayMs");
        long activeMs = reported.isIntegralNumber() ? reported.longValue() : wallMs - pausedMs;
        if (pausedAt != null || wallMs < 0 || activeMs < 0 || activeMs > wallMs + 1000
                || reported.isIntegralNumber() && activeMs > terminal.raw().path("elapsedMs").asLong() + 1000
                || stageStart != null && (!reported.isIntegralNumber() || activeMs < stageStart)) return null;
        var result = OfficialLessonResult.grade(lesson, issued.difficulty(), issued.input(), proof,
                stageStart == null ? mistakes : roundMistakes, roundMistakes,
                stageStart == null ? activeMs : activeMs - stageStart, limit);
        return new LessonAttemptScore(issued.id(), null, Math.min(128, proof.size()), mistakes,
                result.score(), result.stars());
    }

    private boolean hasUndoGesture(String lesson, JsonNode event) {
        var details = event.path("details");
        return switch (lesson) {
            case "quick" -> details.path("destination").asInt(-1) == 0 && details.path("from").asInt() > 0;
            case "merge" -> details.path("destination").isIntegralNumber()
                    && details.path("destination").asInt() != event.path("target").asInt();
            case "graph-basics" -> "remove".equals(details.path("gesture").asText());
            default -> false;
        };
    }
}
