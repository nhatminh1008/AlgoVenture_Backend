package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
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

    public record IssuedMatrixChallenge(String clientAttemptId, List<MatrixTrace.Board> boards) {
    }

    private record MatrixDeck(List<MatrixTrace.Board> boards) {
    }

    @Transactional
    public IssuedMatrixChallenge issue(Authentication authentication, String lessonId, String assignmentId) {
        if (!MatrixTrace.supports(lessonId)
                || algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty()) {
            throw new ResourceNotFoundException();
        }
        String userId = accounts.byEmail(authentication.getName()).id();
        if (assignmentId != null) portal.learnerAssignment(userId, assignmentId, lessonId);
        var boards = MatrixTrace.issue(lessonId);
        String attemptId = portal.id();
        challenges.save(new GameChallenge(attemptId, userId, lessonId, assignmentId,
                GameDifficulty.EASY.value(), portal.encode(new MatrixDeck(boards))));
        return new IssuedMatrixChallenge(attemptId, boards);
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
