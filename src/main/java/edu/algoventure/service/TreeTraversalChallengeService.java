package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TreeTraversalChallengeService {
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedTreeTraversal(String clientAttemptId, int timeLimitSeconds,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<TreeTraversalTrace.Round> rounds,
                                      boolean flexibleWithinLevel,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Integer treeActionVersion,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
    }

    public boolean supports(String lessonId) {
        return TreeTraversalTrace.supports(lessonId);
    }

    @Transactional
    public IssuedTreeTraversal issue(Authentication auth, String lessonId, String client, String assignmentId,
                                     boolean includeNodes, boolean randomRules, boolean stageTimers,
                                     int requestedActionVersion, UUID clientRequestId) {
        if (!supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        if (!"web".equals(client) && !"unity".equals(client)) {
            throw ApplicationException.validationFailed("Nền tảng duyệt cây không hợp lệ.");
        }
        String userId = accounts.idByEmail(auth.getName());
        var request = issuance.open(userId, lessonId, assignmentId, 1, null, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), TreeTraversalTrace.Board.class);
            return new IssuedTreeTraversal(id, previous.getTimeLimitSeconds(), deck.rounds(), deck.flexibleWithinLevel(),
                    deck.stageTimeLimits(), deck.treeActionVersion(), request.elapsedSinceIssueMs());
        }
        boolean bfs = "tree-bfs".equals(lessonId);
        boolean unity = "unity".equals(client);
        var board = TreeTraversalTrace.issue(bfs, unity && includeNodes, unity && includeNodes && randomRules);
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = LessonConfiguration.assignmentTimeLimit(request.config()).orElse(lessonConfig.timeLimit());
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(unity && includeNodes && stageTimers, assignmentId);
        Integer actionVersion = unity && includeNodes && requestedActionVersion == TreeTraversalTrace.ACTION_VERSION
                ? TreeTraversalTrace.ACTION_VERSION : null;
        var issuedBoard = new TreeTraversalTrace.Board(board.breadthFirst(), board.flexibleWithinLevel(), board.sizes(),
                board.rounds(), stageTimeLimits, actionVersion);
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, "hard", portal.encode(issuedBoard), limit));
        return new IssuedTreeTraversal(id, limit, board.rounds(), board.flexibleWithinLevel(), stageTimeLimits, actionVersion, null);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt duyệt cây không khớp đề máy chủ đã cấp."));
        var board = portal.decode(row.getInputJson(), TreeTraversalTrace.Board.class);
        if (!TreeTraversalTrace.matches(board, request.getActions(), 0, true)) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng duyệt cây.");
        }
    }
}
