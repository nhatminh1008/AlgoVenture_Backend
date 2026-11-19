package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.OfficialLessonResult;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OfficialLessonScores {
    private static final Set<String> BENIGN_ACTIONS = Set.of("round_control", "remove_control",
            "undo_control", "non_decision_action", "repeated_read_control");

    private final JdbcTemplate jdbc;
    private final PortalService portal;
    private final GameChallengeRepository challenges;
    private final LearningAttemptRepository attempts;
    private final LearningInteractionRepository interactions;

    // Called after the existing challenge verifier and completion business rules have run.
    public Optional<LessonAttemptScore> calculate(String user, CompleteLessonRequest request, Instant submittedAt) {
        String id = request.getClientAttemptId().toString();
        String lesson = request.getLessonId();
        if (!OfficialLessonResult.supports(lesson)) return Optional.empty();
        var issued = challenges.findById(id).filter(row -> user.equals(row.getUserId())
                && lesson.equals(row.getLessonId()) && Objects.equals(request.getAssignmentId(), row.getAssignmentId())
                && row.getResultConfig() != null && row.getIssuedAt() != null).orElse(null);
        if (issued == null) return Optional.empty();

        var config = LessonConfiguration.from(portal.decode(issued.getResultConfig(), JsonNode.class));
        int limit = issued.getTimeLimitSeconds() == null ? config.timeLimitFor(issued.getDifficulty()) : issued.getTimeLimitSeconds();
        var proof = request.getActions() == null ? List.<GameplayActionRequest>of() : request.getActions();
        boolean deterministic = OfficialLessonResult.deterministic(lesson);
        var input = portal.decode(issued.getInputJson(), JsonNode.class);
        var evidence = evidence(user, id, request, issued, input.hasNonNull("goal") || input.hasNonNull("sortOrder")
                && (lesson.equals("stack-mixed") || lesson.equals("queue-mixed")));
        if (!deterministic && evidence.isEmpty()) return Optional.empty();

        long serverElapsed = Math.max(0, Duration.between(issued.getIssuedAt(), submittedAt).toMillis());
        var metrics = evidence.orElse(new Evidence(proof.size(), 0, 0, serverElapsed, false));
        var value = OfficialLessonResult.grade(lesson, GameDifficulty.fromValue(issued.getDifficulty()),
                input, proof, metrics.stageTiming() ? metrics.finalRoundMistakes() : metrics.mistakes(),
                metrics.finalRoundMistakes(),
                metrics.elapsedMs(), limit);
        return Optional.of(new LessonAttemptScore(id, null, metrics.moves(), metrics.mistakes(), value.score(), value.stars()));
    }

    private Optional<Evidence> evidence(String user, String id, CompleteLessonRequest request, GameChallenge issued,
                                        boolean replayedCollection) {
        String lesson = issued.getLessonId();
        var attempt = attempts.findById(new LearningAttemptId(user, id)).filter(row -> lesson.equals(row.getLessonId())
                && row.getStatus() == AttemptStatus.COMPLETED).orElse(null);
        if (attempt == null) return Optional.empty();
        var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
        if (!validMetadata(metadata, request, issued)) return Optional.empty();
        var rows = interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo(user, id);
        boolean bubble = "bubble".equals(lesson);
        if (rows.size() < 2 || rows.size() != attempt.getEventCount()
                || (!bubble && !"started".equals(rows.getFirst().getKind()))
                || !"completed".equals(rows.getLast().getKind())) return Optional.empty();
        var terminal = portal.decode(rows.getLast().getEvaluation(), JsonNode.class);
        boolean verified = bubble || terminal.path(MatrixTrace.supports(lesson)
                ? "matrixCompletionVerified" : "completionVerified").asBoolean(false);
        if (!verified) return Optional.empty();

        Instant pause = null;
        long pausedMs = 0;
        Long stageStartMs = null;
        boolean stagedTiming = MatrixTrace.supports(lesson) || TreeWorkTrace.supports(lesson)
                || "tree-dfs".equals(lesson) || "tree-bfs".equals(lesson);
        int mistakes = 0, finalRoundMistakes = 0, moves = 0;
        for (var row : rows) {
            switch (row.getKind()) {
                case "pause" -> pause = row.getReceivedAt();
                case "resume" -> {
                    if (pause == null) return Optional.empty();
                    pausedMs += Duration.between(pause, row.getReceivedAt()).toMillis();
                    pause = null;
                }
                case "stage" -> {
                    finalRoundMistakes = 0;
                    if (stagedTiming) {
                        var event = portal.decode(row.getRawEvent(), JsonNode.class);
                        var boundary = event.path("details").path("activePlayMs");
                        if (!boundary.isMissingNode()) {
                            long elapsed = boundary.asLong(-1);
                            if (!boundary.isIntegralNumber() || elapsed < (stageStartMs == null ? 0 : stageStartMs)
                                    || elapsed > event.path("elapsedMs").asLong() + 1000) return Optional.empty();
                            stageStartMs = elapsed;
                        } else if (stageStartMs != null) return Optional.empty();
                    }
                }
                case "action", "move" -> {
                    var item = portal.decode(row.getEvaluation(), JsonNode.class);
                    if (!item.path("serverVerified").asBoolean() || !item.path("inputVerified").asBoolean()) {
                        if (!BENIGN_ACTIONS.contains(item.path("reason").asText())) return Optional.empty();
                        if ("undo_control".equals(item.path("reason").asText())
                                && !hasUndoGesture(lesson, portal.decode(row.getRawEvent(), JsonNode.class))) return Optional.empty();
                    } else if (item.path("correct").asBoolean()) {
                        if (!replayedCollection || !"check".equals(portal.decode(row.getRawEvent(), JsonNode.class).path("action").asText())) moves++;
                    } else {
                        mistakes++;
                        finalRoundMistakes++;
                    }
                }
                default -> { }
            }
        }
        long totalMs = Duration.between(issued.getIssuedAt(), rows.getLast().getReceivedAt()).toMillis();
        if (pause != null || totalMs < 0) return Optional.empty();
        var end = portal.decode(rows.getLast().getRawEvent(), JsonNode.class);
        var reported = bubble && metadata.path("timingRulesVersion").asInt() == 1
                ? end.path("elapsedMs") : end.path("details").path("activePlayMs");
        long activeMs = reported.isIntegralNumber() ? reported.longValue() : totalMs - pausedMs;
        if (activeMs < 0 || activeMs > totalMs + 1000 || (reported.isIntegralNumber() && !bubble
                && activeMs > end.path("elapsedMs").asLong() + 1000)) return Optional.empty();
        if (stageStartMs != null && (!reported.isIntegralNumber() || activeMs < stageStartMs)) return Optional.empty();
        if (!bubble && !MatrixTrace.supports(lesson) && !replayedCollection) moves = request.getActions() == null ? moves : request.getActions().size();
        return Optional.of(new Evidence(Math.min(128, moves), mistakes, finalRoundMistakes,
                stageStartMs == null ? activeMs : activeMs - stageStartMs, stageStartMs != null));
    }

    private boolean validMetadata(JsonNode metadata, CompleteLessonRequest request, GameChallenge issued) {
        String source = request.getAssignmentId() == null ? PracticeSource.MAP.value() : PracticeSource.CLASSROOM.value();
        if (!source.equals(metadata.path("source").asText())
                || !Objects.equals(request.getAssignmentId(), metadata.path("assignmentId").asText(null))
                || !issued.getDifficulty().equals(metadata.path("difficulty").asText())
                || !"play".equals(metadata.path("mode").asText()) || metadata.hasNonNull("activity")) return false;
        if ("bubble".equals(issued.getLessonId())) return "bubble-v1".equals(metadata.path("engineVersion").asText());
        return issued.getId().equals(metadata.path("serverChallengeId").asText())
                && metadata.path("stage").asInt() == request.getStage()
                && "gameplay-v1".equals(metadata.path("engineVersion").asText());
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

    private record Evidence(int moves, int mistakes, int finalRoundMistakes, long elapsedMs, boolean stageTiming) {}

    public void persist(String userId, LessonAttemptScore result) {
        jdbc.update("""
                insert into lesson_attempt_scores
                    (user_id, client_attempt_id, configuration_version, valid_moves, verified_errors, score, stars, time_score)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, userId, result.clientAttemptId(), result.configurationVersion(), result.validMoves(),
                result.verifiedErrors(), result.score(), result.stars(), result.timeScore());
    }

    public Optional<LessonAttemptScore> find(String userId, String attemptId) {
        return jdbc.query("""
                select configuration_version, valid_moves, verified_errors, score, stars, time_score
                from lesson_attempt_scores where user_id = ? and client_attempt_id = ?
                """, (row, number) -> new LessonAttemptScore(attemptId, row.getObject("configuration_version", Long.class),
                row.getInt("valid_moves"), row.getInt("verified_errors"), row.getObject("score", Integer.class), row.getInt("stars"), row.getObject("time_score", Integer.class)),
                userId, attemptId).stream().findFirst();
    }
}
