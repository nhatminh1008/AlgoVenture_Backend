package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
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
public class TreeTraversalChallengeService {
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final PortalService portal;

    public record IssuedTreeTraversal(String clientAttemptId, int timeLimitSeconds,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<TreeTraversalTrace.Round> rounds,
                                      boolean flexibleWithinLevel,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Integer treeActionVersion,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Integer classroomStage,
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
        var algorithm = issuance.publishedLesson(lessonId, assignmentId);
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
                    deck.stageTimeLimits(), deck.treeActionVersion(), deck.classroomStage(), request.elapsedSinceIssueMs());
        }
        boolean bfs = "tree-bfs".equals(lessonId);
        boolean unity = "unity".equals(client);
        Integer stage = request.courseStage();
        var board = TreeTraversalTrace.issue(bfs, unity && includeNodes, unity && includeNodes && randomRules, stage);
        var lessonConfig = issuance.configuration(algorithm);
        int limit = request.timeLimitOr(lessonConfig.timeLimit());
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(unity && includeNodes && stageTimers, assignmentId);
        Integer actionVersion = unity && includeNodes && requestedActionVersion == TreeTraversalTrace.ACTION_VERSION
                ? TreeTraversalTrace.ACTION_VERSION : null;
        var issuedBoard = new TreeTraversalTrace.Board(board.breadthFirst(), board.flexibleWithinLevel(), board.sizes(),
                board.rounds(), stageTimeLimits, actionVersion, stage);
        issuance.persist(new GameChallenge(id, userId, lessonId, assignmentId, "hard", portal.encode(issuedBoard), limit));
        return new IssuedTreeTraversal(id, limit, board.rounds(), board.flexibleWithinLevel(), stageTimeLimits, actionVersion, stage, null);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = issuance.requireIssued(userId, request, "Lượt duyệt cây không khớp đề máy chủ đã cấp.");
        var board = portal.decode(row.getInputJson(), TreeTraversalTrace.Board.class);
        int offset = board.classroomStage() == null ? 0 : board.classroomStage() - 1;
        if ((board.classroomStage() != null && request.getStage() != board.classroomStage())
                || !TreeTraversalTrace.matches(board, request.getActions(), offset, true)) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng duyệt cây.");
        }
    }
}
