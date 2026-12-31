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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Called inside the transaction that stores the board. A retry can only read an unstarted board. */
@Component
@RequiredArgsConstructor
public class ChallengeIssuance {
    private final ClassroomGames classroomGames;
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final EntityManager entityManager;
    private final LearningAttemptRepository attempts;
    private final GameDatabaseClock clock;

    public Algorithm publishedLesson(String lessonId, String assignmentId) {
        return requirePublished(algorithms.findById(lessonId).orElseThrow(ResourceNotFoundException::new),assignmentId);
    }

    static Algorithm requirePublished(Algorithm lesson, String assignmentId) {
        if (lesson.getStatus() == AlgorithmStatus.PUBLISHED) return lesson;
        if (assignmentId != null && lesson.getStatus() == AlgorithmStatus.DRAFT)
            throw ApplicationException.algorithmMaintenance();
        throw new ResourceNotFoundException();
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
    public void persist(GameChallenge challenge) {
        classroomGames.markIssued(challenge);
        entityManager.persist(challenge);
        // The database sets issued_at on INSERT. Materialize it before another operation
        // in this transaction can accept a log or grant a replacement.
        entityManager.flush();
    }

    public record Request(String id, Map<String, Object> config, GameChallenge previous, Long elapsedSinceIssueMs) {
        // Engine validators need a level. A teacher-provided sequence has no assigned level.
        public String visibleDifficulty(String engineLevel) {
            return config != null && config.get("input") != null ? null : engineLevel;
        }
        // An explicit classroom stage is a single round. Legacy assignments without a
        // stage list still represent a complete course. Replays use the persisted deck.
        Integer courseStage() {
            return config != null && config.get("stages") instanceof java.util.List<?> stages && !stages.isEmpty()
                    ? ClassroomGames.selected(1) : null;
        }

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

    // Device checks and issuance must identify the same board, including old Bubble and Search clients.
    public static String requestBoardId(String userId, String lessonId, UUID clientRequestId) {
        String namespace = switch (lessonId) {
            case "bubble" -> "assigned-bubble:";
            case "linear", "binary" -> "assigned-search:";
            default -> "assigned-challenge:";
        };
        return UUID.nameUUIDFromBytes((namespace + userId + ":" + clientRequestId)
                .getBytes(StandardCharsets.UTF_8)).toString();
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
            id = requestBoardId(userId, lessonId, clientRequestId);
            var previous = challenges.findById(id);
            if (previous.isPresent()) return recover(previous.get(), userId, lessonId, assignmentId, stage);
        }
        var assignment = portal.learnerAssignmentForAttempt(userId, assignmentId, lessonId, stage);
        return new Request(id, classroomGames.configuration(assignment,userId,lessonId,stage,true), null, null);
    }

    // A replacement may leave the same lesson playable while invalidating one particular board.
    // Polls never issue a board or consume a right. Return elapsed time even when the round has
    // timed out so Unity can finish that round and still offer normal replays before the deadline.
    public record BoardTime(long elapsedMs, long rawElapsedMs) {}

    public BoardTime elapsedForAccess(UUID attempt, String userId, String lessonId, String assignmentId,
                                 Integer stage, Instant now) {
        var issued = challenges.findIssued(attempt.toString(), userId, lessonId, assignmentId)
                .filter(row -> stage == null || row.getClassroomStage() == null || stage.equals(row.getClassroomStage()))
                .orElseThrow(() -> ApplicationException.challengeUnavailable("Lượt chơi không khớp chặng được giao."));
        classroomGames.checkIssued(issued);
        var start = issued.getIssuedAt();
        return new BoardTime(Math.max(0, Duration.between(start, classroomGames.effectiveTime(issued, now)).toMillis()),
                Math.max(0, Duration.between(start, now).toMillis()));
    }

    private Request recover(GameChallenge issued, String userId, String lessonId, String assignmentId, int stage) {
        if (!userId.equals(issued.getUserId()) || !assignmentId.equals(issued.getAssignmentId())
                || !lessonId.equals(issued.getLessonId())
                || (lessonId.startsWith("linked-") && !GameDifficulty.values()[stage - 1].value().equals(issued.getDifficulty())))
            throw ApplicationException.challengeUnavailable("Mã yêu cầu đã dùng cho đề khác.");
        var assignment = portal.learnerAssignment(userId, assignmentId, lessonId);
        int issuedStage=issued.getClassroomStage()==null?stage:issued.getClassroomStage();
        if (issuedStage != ClassroomGames.selected(stage))
            throw ApplicationException.challengeUnavailable("Mã yêu cầu đã dùng cho chặng khác.");
        classroomGames.checkIssued(issued);
        classroomGames.validate(assignment,userId,lessonId,issuedStage);
        var now = classroomGames.effectiveTime(issued,clock.now());
        if (!issued.acceptsSubmissionAt(now) || attempts.hasTerminalLogForChallenge(userId, lessonId, issued.getId()))
            throw ApplicationException.challengeUnavailable("Lượt chơi đã kết thúc hoặc đã hết thời gian.");
        return new Request(issued.getId(), assignment.getLessonConfigs().get(lessonId), issued,
                Duration.between(issued.getIssuedAt(), now).toMillis());
    }
}
