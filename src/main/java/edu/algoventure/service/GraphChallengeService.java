package edu.algoventure.service;

import edu.algoventure.service.impl.MapDifficultyAccess;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;


import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GraphChallengeService {
    private final AccountService accounts;
    private final MapDifficultyAccess difficultyAccess;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IssuedGraphChallenge(String clientAttemptId, int timeLimitSeconds, GraphTrace.Board graph) {
    }

    @Transactional
    public IssuedGraphChallenge issue(Authentication auth, String lessonId, String assignmentId, String client, int level,
                                      boolean randomInput, boolean manualDiscovery, boolean dfsStack, int dfsStackVersion) {
        if (!GraphTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        boolean web = "web".equals(client);
        boolean generated = randomInput && "unity".equals(client);
        boolean stackDfs = dfsStack && generated && "dfs".equals(lessonId);
        if (stackDfs && !GraphTrace.supportsDfsStackVersion(dfsStackVersion))
            throw ApplicationException.validationFailed("Phiên bản Stack của bài DFS không hợp lệ.");
        boolean webBasics = web && "graph-basics".equals(lessonId);
        if ((!web && !"unity".equals(client)) || level < 0 || level > 2 || (webBasics && level != 0)
                || (!webBasics && !generated && assignmentId == null && level != 2)) {
            throw ApplicationException.validationFailed("Cấp độ đồ thị không hợp lệ.");
        }
        String userId = accounts.idByEmail(auth.getName());
        var assignmentConfig = assignmentId == null ? null : portal.learnerAssignmentForAttempt(userId, assignmentId, lessonId, 1)
                .getLessonConfigs().get(lessonId);
        if (assignmentId == null) difficultyAccess.require(userId, algorithm, GameDifficulty.values()[level]);
        String difficulty = switch (level) {
            case 0 -> "easy";
            case 1 -> "medium";
            default -> "hard";
        };
        String id = portal.id();
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = LessonConfiguration.assignmentTimeLimit(assignmentConfig).orElse(lessonConfig.timeLimitFor(difficulty));
        boolean manual = generated && GraphTrace.supportsManualDiscovery(lessonId) && level > 0 && (stackDfs || manualDiscovery);
        var board = generated ? GraphTrace.generate(lessonId, level, manual) : GraphTrace.board(lessonId, level);
        if (stackDfs)
            board = new GraphTrace.Board(board.edges(), board.budget(), manual, null, dfsStackVersion);
        else if (!web && "graph-basics".equals(lessonId))
            board = new GraphTrace.Board(board.edges(), board.budget(), board.manualDiscovery(), GraphTrace.ROAD_ACTION_VERSION);
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty, portal.encode(board), limit));
        return new IssuedGraphChallenge(id, limit, generated ? board : null);
    }

    public GameDifficulty verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt đồ thị không khớp đề máy chủ đã cấp."));
        var board = portal.decode(challenge.getInputJson(), GraphTrace.Board.class);
        if (!GraphTrace.verifies(challenge.getLessonId(), board, request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài đồ thị.");
        }
        // The legacy web Basics course has one published level.
        if (request.getAssignmentId() == null && "graph-basics".equals(challenge.getLessonId())
                && challenge.getDifficulty().equals("easy") && board.equals(GraphTrace.board("graph-basics", 0)))
            return GameDifficulty.HARD;
        return GameDifficulty.fromValue(challenge.getDifficulty());
    }
}
