package edu.algoventure.service;

import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GraphChallengeService {
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedGraphChallenge(String clientAttemptId) {
    }

    @Transactional
    public IssuedGraphChallenge issue(Authentication auth, String lessonId, String assignmentId, String client, int level) {
        if (!GraphTrace.supports(lessonId) || algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty()) {
            throw new ResourceNotFoundException();
        }
        boolean web = "web".equals(client);
        boolean webBasics = web && "graph-basics".equals(lessonId);
        if ((!web && !"unity".equals(client)) || level < 0 || level > 2 || (webBasics && level != 0)
                || (!webBasics && assignmentId == null && level != 2)) {
            throw ApplicationException.validationFailed("Cấp độ đồ thị không hợp lệ.");
        }
        String userId = accounts.byEmail(auth.getName()).id();
        if (assignmentId != null) portal.learnerAssignment(userId, assignmentId, lessonId);
        String difficulty = switch (level) {
            case 0 -> "easy";
            case 1 -> "medium";
            default -> "hard";
        };
        String id = portal.id();
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty,
                portal.encode(GraphTrace.board(lessonId, level))));
        return new IssuedGraphChallenge(id);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findById(request.getClientAttemptId().toString())
                .filter(row -> userId.equals(row.getUserId()) && request.getLessonId().equals(row.getLessonId())
                        && Objects.equals(request.getAssignmentId(), row.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt đồ thị không khớp đề máy chủ đã cấp."));
        var board = portal.decode(challenge.getInputJson(), GraphTrace.Board.class);
        if (!GraphTrace.verifies(challenge.getLessonId(), board, request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài đồ thị.");
        }
    }
}
