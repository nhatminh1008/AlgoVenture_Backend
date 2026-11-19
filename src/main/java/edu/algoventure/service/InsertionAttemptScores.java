package edu.algoventure.service;

import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.LessonTiming;
import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.InsertionTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;

import java.util.Objects;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class InsertionAttemptScores {
    private final ObjectMapper json;
    private final PortalService portal;
    private final LearningAttemptRepository attempts;
    private final LearningInteractionRepository interactions;

    public Optional<LessonAttemptScore> calculate(String userId, CompleteLessonRequest request,
                                                  SortChallengeService.VerifiedSort verified) {
        var version = verified.deck().scoring();
        if (version == null || !InsertionScoringConfigurations.FORMULA.equals(version.formula()))
            return Optional.empty();
        String id = request.getClientAttemptId().toString();
        var attempt = attempts.findById(new LearningAttemptId(userId, id))
                .filter(row -> request.getLessonId().equals(row.getLessonId()) && row.getStatus() == AttemptStatus.COMPLETED)
                .orElse(null);
        if (attempt == null) return Optional.empty();
        var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
        String source = request.getAssignmentId() == null ? PracticeSource.MAP.value() : PracticeSource.CLASSROOM.value();
        JsonNode input = json.valueToTree(verified.deck().input());
        if (!id.equals(metadata.path("serverChallengeId").asText()) || metadata.path("stage").asInt() != request.getStage()
                || !source.equals(metadata.path("source").asText())
                || !Objects.equals(request.getAssignmentId(), metadata.path("assignmentId").asText(null))
                || !verified.challenge().getDifficulty().equals(metadata.path("difficulty").asText())
                || !request.getLessonId().equals(metadata.path("lessonId").asText())
                || metadata.path("schemaVersion").asInt() != 1 || !"gameplay-v1".equals(metadata.path("engineVersion").asText())
                || !"play".equals(metadata.path("mode").asText()) || metadata.hasNonNull("activity")
                || !input.equals(metadata.path("inputSnapshot").path("input"))) return Optional.empty();

        var rows = interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo(userId, id);
        if (rows.size() < 2 || rows.size() != attempt.getEventCount()) return Optional.empty();
        var events = rows.stream().map(row -> portal.decode(row.getRawEvent(), GameplayEventRequest.class)).toList();
        var details = events.getLast().getDetails();
        var activePlay = details == null ? null : details.get("activePlayMs");
        boolean usesSharedTiming = activePlay != null && activePlay.isIntegralNumber();
        long availableMs = Duration.between(verified.challenge().getIssuedAt(), rows.getLast().getReceivedAt()).toMillis();
        if (usesSharedTiming ? activePlay.longValue() < 0 || activePlay.longValue() > availableMs + 1000
                || activePlay.longValue() > events.getLast().getElapsedMs() + 1000L
                : !verified.challenge().acceptsSubmissionAt(rows.getLast().getReceivedAt())) return Optional.empty();
        var started = events.getFirst().getInputSnapshot();
        if (started != null && !input.equals(started.path("input"))) return Optional.empty();

        return InsertionTrace.replay(SortOrder.normalize(verified.deck().input(), verified.deck().sortOrder()), events, request.getActions()).map(metrics -> {
            if (usesSharedTiming) {
                int score = Math.max(0, metrics.validMoves() * 100 - metrics.verifiedErrors() * 25);
                int stars = LessonTiming.stars(activePlay.longValue(), verified.challenge().getTimeLimitSeconds() * 1000L,
                        metrics.verifiedErrors());
                return new LessonAttemptScore(id, null, metrics.validMoves(), metrics.verifiedErrors(), score, stars);
            }
            int score = Math.max(0, metrics.validMoves() * version.pointsPerStep()
                    - metrics.verifiedErrors() * version.penaltyPerError());
            int stars = (int) version.starThresholds().stream().filter(threshold -> score >= threshold).count();
            return new LessonAttemptScore(id, version.version(), metrics.validMoves(), metrics.verifiedErrors(), score, stars);
        });
    }
}
