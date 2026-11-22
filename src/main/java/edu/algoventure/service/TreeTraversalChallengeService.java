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
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TreeTraversalChallengeService {
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedTreeTraversal(String clientAttemptId, int timeLimitSeconds,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<TreeTraversalTrace.Round> rounds,
                                      boolean flexibleWithinLevel,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Integer treeActionVersion) {
    }

    public boolean supports(String lessonId) {
        return TreeTraversalTrace.supports(lessonId);
    }

    @Transactional
    public IssuedTreeTraversal issue(Authentication auth, String lessonId, String client, String assignmentId,
                                     boolean includeNodes, boolean randomRules, boolean stageTimers,
                                     int requestedActionVersion) {
        if (!supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        if (!"web".equals(client) && !"unity".equals(client)) {
            throw ApplicationException.validationFailed("Nền tảng duyệt cây không hợp lệ.");
        }
        String userId = accounts.byEmail(auth.getName()).id();
        var assignmentConfig = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId)
                .getLessonConfigs().get(lessonId);
        boolean bfs = "tree-bfs".equals(lessonId);
        boolean unity = "unity".equals(client);
        var board = TreeTraversalTrace.issue(bfs, unity && includeNodes, unity && includeNodes && randomRules);
        String id = portal.id();
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = assignmentConfig != null && assignmentConfig.get("timeLimitSeconds") instanceof Number time
                ? time.intValue() : lessonConfig.timeLimit();
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(unity && includeNodes && stageTimers, assignmentId);
        Integer actionVersion = unity && includeNodes && requestedActionVersion == TreeTraversalTrace.ACTION_VERSION
                ? TreeTraversalTrace.ACTION_VERSION : null;
        var issuedBoard = new TreeTraversalTrace.Board(board.breadthFirst(), board.flexibleWithinLevel(), board.sizes(),
                board.rounds(), stageTimeLimits, actionVersion);
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, "hard", portal.encode(issuedBoard), limit));
        return new IssuedTreeTraversal(id, limit, board.rounds(), board.flexibleWithinLevel(), stageTimeLimits, actionVersion);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findById(request.getClientAttemptId().toString())
                .filter(challenge -> userId.equals(challenge.getUserId()) && request.getLessonId().equals(challenge.getLessonId())
                        && Objects.equals(request.getAssignmentId(), challenge.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt duyệt cây không khớp đề máy chủ đã cấp."));
        var board = portal.decode(row.getInputJson(), TreeTraversalTrace.Board.class);
        if (!TreeTraversalTrace.matches(board, request.getActions(), 0, true)) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng duyệt cây.");
        }
    }
}
