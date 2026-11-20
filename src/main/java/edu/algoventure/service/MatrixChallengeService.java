package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.util.List;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MatrixChallengeService {
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedMatrixChallenge(String clientAttemptId, List<MatrixTrace.Board> boards, int timeLimitSeconds,
                                        @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits) {
    }

    private record MatrixDeck(List<MatrixTrace.Board> boards,
                              @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits) {
    }

    @Transactional
    public IssuedMatrixChallenge issue(Authentication authentication, String lessonId, String assignmentId, boolean stageTimers) {
        if (!MatrixTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        String userId = accounts.byEmail(authentication.getName()).id();
        var assignmentConfig = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId)
                .getLessonConfigs().get(lessonId);
        var boards = MatrixTrace.issue(lessonId);
        String attemptId = portal.id();
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = assignmentConfig != null && assignmentConfig.get("timeLimitSeconds") instanceof Number time
                ? time.intValue() : lessonConfig.timeLimit();
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(stageTimers, assignmentId);
        challenges.save(new GameChallenge(attemptId, userId, lessonId, assignmentId,
                GameDifficulty.EASY.value(), portal.encode(new MatrixDeck(boards, stageTimeLimits)), limit));
        return new IssuedMatrixChallenge(attemptId, boards, limit, stageTimeLimits);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findById(request.getClientAttemptId().toString())
                .filter(row -> userId.equals(row.getUserId()) && request.getLessonId().equals(row.getLessonId())
                        && Objects.equals(request.getAssignmentId(), row.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt Matrix không khớp đề máy chủ đã cấp."));
        var deck = portal.decode(challenge.getInputJson(), JsonNode.class);
        if (!MatrixTrace.verifiesCourse(challenge.getLessonId(), deck.path("boards"), request.getActions())) {
            throw ApplicationException.validationFailed("Hãy hoàn thành đủ ba chặng của đề Matrix đã cấp.");
        }
    }
}
