package edu.algoventure.service;

import edu.algoventure.service.impl.MapDifficultyAccess;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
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


import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GraphChallengeService {
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final MapDifficultyAccess difficultyAccess;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final MapExerciseCatalog mapExercises;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IssuedGraphChallenge(String clientAttemptId, int timeLimitSeconds, GraphTrace.Board graph,
                                       String difficulty, Long elapsedSinceIssueMs) {
    }

    @Transactional
    public IssuedGraphChallenge issue(Authentication auth, String lessonId, String assignmentId, String client, int level,
                                      boolean randomInput, boolean manualDiscovery, boolean dfsStack, int dfsStackVersion,
                                      boolean dijkstraNumberLine, boolean dijkstraTraceBack, String exerciseId, UUID clientRequestId,
                                      boolean acceptAssignedDifficulty) {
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
        var request = issuance.open(userId, lessonId, assignmentId, 1, exerciseId, clientRequestId);
        var requested = GameDifficulty.values()[level];
        var effective = assignmentId == null ? requested
                : request.difficultyForClient(lessonId, requested, webBasics || generated && acceptAssignedDifficulty);
        if (webBasics && effective != GameDifficulty.EASY)
            throw ApplicationException.validationFailed("Hãy mở bài đồ thị này trên ứng dụng.");
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var board = portal.decode(previous.getInputJson(), GraphTrace.Board.class);
            return new IssuedGraphChallenge(id, previous.getTimeLimitSeconds(), generated ? board : null,
                    previous.getDifficulty(), request.elapsedSinceIssueMs());
        }
        if (assignmentId == null) difficultyAccess.require(userId, algorithm, effective);
        level = effective.ordinal();
        String difficulty = effective.value();
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = LessonConfiguration.assignmentTimeLimit(request.config()).orElse(lessonConfig.timeLimitFor(difficulty));
        boolean manual = generated && GraphTrace.supportsManualDiscovery(lessonId) && level > 0 && (stackDfs || manualDiscovery);
        var selected = exerciseId == null ? null : mapExercises.require(userId, lessonId, level, assignmentId, exerciseId, lessonConfig);
        if (selected != null && (!generated || selected.path("manualDiscovery").asBoolean() != manual))
            throw new ResourceNotFoundException();
        var board = selected != null ? portal.decode(selected.toString(), GraphTrace.Board.class) : generated ? GraphTrace.generate(lessonId, level, manual) : GraphTrace.board(lessonId, level);
        if (stackDfs)
            board = new GraphTrace.Board(board.edges(), board.budget(), manual, null, dfsStackVersion);
        else if (!web && "graph-basics".equals(lessonId))
            board = new GraphTrace.Board(board.edges(), board.budget(), board.manualDiscovery(), GraphTrace.ROAD_ACTION_VERSION);
        else if ("dijkstra".equals(lessonId)) {
            var numberLineBoard = new GraphTrace.Board(board.edges(), board.budget(), false, null, null,
                    level == 2 && dijkstraTraceBack);
            if (!GraphTrace.validBoard(lessonId, numberLineBoard))
                throw ApplicationException.validationFailed("Đề Dijkstra phải có trọng số cạnh từ 1 đến 9.");
            board = dijkstraNumberLine && generated ? numberLineBoard : new GraphTrace.Board(board.edges(), board.budget());
        }
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty, portal.encode(board), limit, exerciseId));
        boolean includeDifficulty = clientRequestId != null || assignmentId != null && acceptAssignedDifficulty;
        return new IssuedGraphChallenge(id, limit, generated ? board : null, includeDifficulty ? difficulty : null, null);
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
