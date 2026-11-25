package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.service.AdaptiveService;
import edu.algoventure.service.PortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BubbleNextActionService {
    private final JdbcTemplate jdbc;
    private final LearningAttemptRepository attempts;
    private final PortalService portal;
    private final AdaptiveService adaptive;

    private record Summary(String difficulty, boolean completed, int elapsedSeconds, int correctMoves, int incorrectMoves) {}

    public BubbleNextActionResponse latest(String userId) {
        return jdbc.query("""
                select bubble_next_action_json from learning_attempts
                where user_id = ? and bubble_next_action_json is not null
                order by received_at desc, client_attempt_id desc limit 1
                """, (row, index) -> portal.decode(row.getString(1), BubbleNextActionResponse.class), userId)
                .stream().findFirst().orElse(null);
    }

    public void record(String userId, String attemptId) {
        boolean recorded = jdbc.queryForObject("""
                select exists (select 1 from learning_attempts
                    where user_id = ? and client_attempt_id = ? and bubble_next_action_json is not null)
                """, Boolean.class, userId, attemptId);
        if (recorded) return;
        var attempt = attempts.findFinishedMapBubbleAttempt(userId, attemptId)
                .orElseThrow(ResourceNotFoundException::new);
        var current = summarize(attempt);
        var replay = replay(userId, attemptId, current);
        var result = choose(attemptId, current, replay);
        // Log uploads update the JPA entity independently; only this conditional write owns the advice.
        jdbc.update("""
                update learning_attempts set bubble_next_action_json = ?
                where user_id = ? and client_attempt_id = ? and bubble_next_action_json is null
                """, portal.encode(result), userId, attemptId);
    }

    private BubbleNextActionResponse choose(String id, Summary current, BubbleNextActionResponse.Replay replay) {
        String fallback = switch (current.difficulty()) {
            case "easy" -> current.completed() ? "medium" : "easy";
            case "medium" -> current.completed() ? "hard" : "easy";
            case "hard" -> current.completed() ? null : "medium";
            default -> throw new ResourceNotFoundException();
        };
        String kind = !current.completed() ? "demo" : fallback == null ? "finished" : "play";
        return new BubbleNextActionResponse(id, current.difficulty(), current.completed(), current.elapsedSeconds(),
                current.correctMoves(), current.incorrectMoves(), kind, fallback, "rules", null, null, replay);
    }

    private BubbleNextActionResponse.Replay replay(String userId, String attemptId, Summary current) {
        var maximum = current.completed() ? GameDifficulty.HARD : GameDifficulty.fromValue(current.difficulty());
        return adaptive.recommendBubbleReplay(userId, UUID.fromString(attemptId), maximum);
    }

    private Summary summarize(LearningAttempt attempt) {
        return jdbc.queryForObject("""
                select coalesce(max((cast(raw_event as jsonb)->>'elapsedMs')::integer), 0) / 1000 elapsed,
                    count(*) filter (where evaluation.correct is true) correct,
                    count(*) filter (where evaluation.correct is false) incorrect
                from learning_interactions event
                cross join lateral jsonb_to_record(cast(event.evaluation as jsonb))
                    as evaluation(correct boolean)
                where user_id = ? and client_attempt_id = ?
                """, (row, index) -> {
                    var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
                    return new Summary(metadata.path("difficulty").asText(), attempt.getStatus() == AttemptStatus.COMPLETED,
                            row.getInt("elapsed"), row.getInt("correct"), row.getInt("incorrect"));
                }, attempt.getUserId(), attempt.getClientAttemptId());
    }
}
