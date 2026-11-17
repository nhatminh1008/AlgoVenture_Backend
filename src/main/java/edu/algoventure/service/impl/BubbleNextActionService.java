package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.PortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class BubbleNextActionService {
    private final JdbcTemplate jdbc;
    private final LearningAttemptRepository attempts;
    private final PortalService portal;
    private final AdaptiveGateway gateway;
    private final GameFeatures features;

    private record Summary(String difficulty, boolean completed, int elapsedSeconds, int timeLimitSeconds, String sortOrder,
            int correctMoves, int incorrectMoves, int firstCorrect, int firstTotal) {}

    public BubbleNextActionResponse latest(String userId) {
        return jdbc.query("""
                select next.action_json from bubble_next_actions next
                join learning_attempts attempt using (user_id, client_attempt_id)
                where next.user_id = ? order by attempt.received_at desc, attempt.client_attempt_id desc limit 1
                """, (row, index) -> portal.decode(row.getString(1), BubbleNextActionResponse.class), userId)
                .stream().findFirst().orElse(null);
    }

    public BubbleNextActionResponse record(String userId, String attemptId) {
        var existing = stored(userId, attemptId);
        if (existing != null) return existing;
        var recent = attempts.findFinishedMapBubbleAttempts(userId, PageRequest.of(0, 60));
        int index = 0;
        while (index < recent.size() && !recent.get(index).getClientAttemptId().equals(attemptId)) index++;
        // A stale upload must never replace the recommendation for a newer attempt.
        if (index == recent.size()) throw new ResourceNotFoundException();
        var current = summarize(recent.get(index));
        var history = new ArrayList<Summary>();
        for (var attempt : recent.subList(index, Math.min(index + 20, recent.size()))) {
            if (Set.of("easy", "medium", "hard").contains(difficulty(attempt))) history.add(summarize(attempt));
        }
        Collections.reverse(history);
        var result = choose(attemptId, current, history);
        jdbc.update("""
                insert into bubble_next_actions (user_id, client_attempt_id, action_json) values (?, ?, ?)
                on conflict (user_id, client_attempt_id) do nothing
                """, userId, attemptId, portal.encode(result));
        return stored(userId, attemptId);
    }

    private BubbleNextActionResponse stored(String userId, String attemptId) {
        return jdbc.query("select action_json from bubble_next_actions where user_id = ? and client_attempt_id = ?",
                (row, index) -> portal.decode(row.getString(1), BubbleNextActionResponse.class), userId, attemptId)
                .stream().findFirst().orElse(null);
    }

    private BubbleNextActionResponse choose(String id, Summary current, List<Summary> history) {
        String fallback = switch (current.difficulty()) {
            case "easy" -> current.completed() ? "medium" : "easy";
            case "medium" -> current.completed() ? "hard" : "easy";
            case "hard" -> current.completed() ? null : "medium";
            default -> throw new ResourceNotFoundException();
        };
        if (!current.completed()) return action(id, current, "demo", fallback, "rules", null, null);
        if (fallback == null) return action(id, current, "finished", null, "rules", null, null);
        if (!"easy".equals(current.difficulty()) || "descending".equals(current.sortOrder()) || !features.enabled("adaptive"))
            return action(id, current, "play", fallback, "rules", null, null);

        var candidates = List.of("medium", "hard");
        var observations = history.stream().filter(row -> !"descending".equals(row.sortOrder())).map(row -> Map.of(
                "difficulty", row.difficulty(), "completed", row.completed(),
                "elapsedFraction", Math.min(1d, (double) row.elapsedSeconds() / row.timeLimitSeconds()),
                "correctMoves", row.correctMoves(), "incorrectMoves", row.incorrectMoves(),
                "firstCorrect", row.firstCorrect(), "firstTotal", row.firstTotal())).toList();
        var predictions = gateway.bubblePassProbabilities(observations, candidates);
        if (predictions == null) return action(id, current, "play", fallback, "rules", null, null);
        var selected = candidates.stream().min(Comparator.comparingDouble(
                level -> Math.abs(predictions.probabilities().get(level) - .70))).orElseThrow();
        return action(id, current, "play", selected, "ai", predictions.probabilities().get(selected), predictions.modelVersion());
    }

    private BubbleNextActionResponse action(String id, Summary current, String kind, String target,
            String source, Double probability, String modelVersion) {
        return new BubbleNextActionResponse(id, current.difficulty(), current.completed(), current.elapsedSeconds(),
                current.correctMoves(), current.incorrectMoves(), kind, target, source, probability, modelVersion);
    }

    private String difficulty(LearningAttempt attempt) {
        return portal.decode(attempt.getMetadata(), JsonNode.class).path("difficulty").asText();
    }

    private Summary summarize(LearningAttempt attempt) {
        return jdbc.queryForObject("""
                select coalesce(max((cast(raw_event as jsonb)->>'elapsedMs')::integer), 0) / 1000 elapsed,
                    count(*) filter (where evaluation.correct is true) correct,
                    count(*) filter (where evaluation.correct is false) incorrect,
                    count(*) filter (where evaluation."firstResponse") first_total,
                    count(*) filter (where evaluation."firstResponse" and evaluation.correct) first_correct
                from learning_interactions event
                cross join lateral jsonb_to_record(cast(event.evaluation as jsonb))
                    as evaluation(correct boolean, "firstResponse" boolean)
                where user_id = ? and client_attempt_id = ?
                """, (row, index) -> {
                    var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
                    int limit = Math.max(1, metadata.path("timeLimitSeconds").asInt(300));
                    return new Summary(metadata.path("difficulty").asText(), attempt.getStatus() == AttemptStatus.COMPLETED,
                            row.getInt("elapsed"), limit, metadata.path("sortOrder").asText("ascending"), row.getInt("correct"), row.getInt("incorrect"),
                            row.getInt("first_correct"), row.getInt("first_total"));
                }, attempt.getUserId(), attempt.getClientAttemptId());
    }
}
