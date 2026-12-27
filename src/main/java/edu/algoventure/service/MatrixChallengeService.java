package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;

import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MatrixChallengeService {
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final PortalService portal;

    public record IssuedMatrixChallenge(String clientAttemptId, List<MatrixTrace.Board> boards, int timeLimitSeconds,
                                        @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
    }

    private record MatrixDeck(List<MatrixTrace.Board> boards,
                              @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits) {
    }

    @Transactional
    public IssuedMatrixChallenge issue(Authentication authentication, String lessonId, String assignmentId, boolean stageTimers, UUID clientRequestId) {
        if (!MatrixTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = issuance.publishedLesson(lessonId);
        String userId = accounts.idByEmail(authentication.getName());
        var request = issuance.open(userId, lessonId, assignmentId, 1, null, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), MatrixDeck.class);
            return new IssuedMatrixChallenge(id, deck.boards(), previous.getTimeLimitSeconds(),
                    deck.stageTimeLimits(), request.elapsedSinceIssueMs());
        }
        var boards = MatrixTrace.issue(lessonId);
        var lessonConfig = issuance.configuration(algorithm);
        int limit = request.timeLimitOr(lessonConfig.timeLimit());
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(stageTimers, assignmentId);
        issuance.persist(new GameChallenge(id, userId, lessonId, assignmentId,
                GameDifficulty.EASY.value(), portal.encode(new MatrixDeck(boards, stageTimeLimits)), limit));
        return new IssuedMatrixChallenge(id, boards, limit, stageTimeLimits, null);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var challenge = issuance.requireIssued(userId, request, "Lượt Matrix không khớp đề máy chủ đã cấp.");
        var deck = portal.decode(challenge.getInputJson(), JsonNode.class);
        if (!MatrixTrace.verifiesCourse(challenge.getLessonId(), deck.path("boards"), request.getActions())) {
            throw ApplicationException.validationFailed("Hãy hoàn thành đủ ba chặng của đề Matrix đã cấp.");
        }
    }
}
