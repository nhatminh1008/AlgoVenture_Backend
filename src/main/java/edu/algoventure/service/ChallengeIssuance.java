package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Algorithm;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Called inside the transaction that stores the board. A retry can only read an unstarted board. */
@Component
@RequiredArgsConstructor
public class ChallengeIssuance {
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final EntityManager entityManager;
    private final LearningAttemptRepository attempts;
    private final GameDatabaseClock clock;

    Algorithm publishedLesson(String lessonId) {
        return algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
    }

    LessonConfiguration configuration(Algorithm algorithm) {
        return LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
    }

    GameChallenge requireIssued(String userId, CompleteLessonRequest request, String mismatchMessage) {
        return challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed(mismatchMessage));
    }

    // open() has already handled retries. A new board with an assigned UUID needs no merge lookup.
    void persist(GameChallenge challenge) {
        entityManager.persist(challenge);
    }

    void persistAndFlush(GameChallenge challenge) {
        persist(challenge);
        challenges.flush();
    }

    public record Request(String id, Map<String, Object> config, GameChallenge previous, Long elapsedSinceIssueMs) {
        int timeLimitOr(int fallback) {
            return LessonConfiguration.assignmentTimeLimit(config).orElse(fallback);
        }

        public GameDifficulty difficultyOr(GameDifficulty fallback) {
            return config != null && config.get("difficulty") instanceof String value
                    ? GameDifficulty.fromValue(value) : fallback;
        }

        // Legacy clients validate and log the level they requested. A retry key by itself
        // does not tell us that a client can play a different level.
        public GameDifficulty difficultyForClient(String lessonId, GameDifficulty requested,
                                                  boolean acceptAssignedDifficulty) {
            var issued = previous == null ? LessonConfiguration.assignedSearchOrGraphDifficulty(lessonId, config)
                    : GameDifficulty.fromValue(previous.getDifficulty());
            if (!acceptAssignedDifficulty && issued != requested)
                throw ApplicationException.validationFailed("Hãy cập nhật ứng dụng để nhận đúng độ khó của bài giao.");
            return issued;
        }
    }

    public Request open(String userId, String lessonId, String assignmentId, int stage,
                        String exerciseId, UUID clientRequestId) {
        if (clientRequestId != null && (assignmentId == null || exerciseId != null))
            throw ApplicationException.validationFailed("Mã yêu cầu chỉ dùng để nhận đề của lớp.");
        if (assignmentId == null) return new Request(portal.id(), null, null, null);

        String id;
        if (clientRequestId == null) {
            id = portal.id();
        } else {
            // Share the upload lock, and preserve the IDs used by earlier Bubble and Search clients.
            accounts.byIdForUpdate(userId);
            String namespace = switch (lessonId) {
                case "bubble" -> "assigned-bubble:";
                case "linear", "binary" -> "assigned-search:";
                default -> "assigned-challenge:";
            };
            id = UUID.nameUUIDFromBytes((namespace + userId + ":" + clientRequestId)
                    .getBytes(StandardCharsets.UTF_8)).toString();
            var previous = challenges.findById(id);
            if (previous.isPresent()) return recover(previous.get(), userId, lessonId, assignmentId, stage);
        }
        var assignment = portal.learnerAssignmentForAttempt(userId, assignmentId, lessonId, stage);
        return new Request(id, assignment.getLessonConfigs().get(lessonId), null, null);
    }

    private Request recover(GameChallenge issued, String userId, String lessonId, String assignmentId, int stage) {
        if (!userId.equals(issued.getUserId()) || !assignmentId.equals(issued.getAssignmentId())
                || !lessonId.equals(issued.getLessonId())
                || (lessonId.startsWith("linked-") && !GameDifficulty.values()[stage - 1].value().equals(issued.getDifficulty())))
            throw ApplicationException.challengeUnavailable("Mã yêu cầu đã dùng cho đề khác.");
        var assignment = portal.learnerAssignment(userId, assignmentId, lessonId);
        portal.requireAssignmentAttemptUncompleted(assignment, userId, lessonId, stage);
        var now = clock.now();
        if (!issued.acceptsSubmissionAt(now) || attempts.hasLogForChallenge(userId, lessonId, issued.getId()))
            throw ApplicationException.challengeUnavailable("Lượt chơi đã bắt đầu hoặc đã hết thời gian.");
        return new Request(issued.getId(), assignment.getLessonConfigs().get(lessonId), issued,
                Duration.between(issued.getIssuedAt(), now).toMillis());
    }
}
