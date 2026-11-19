package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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
                                      @JsonInclude(JsonInclude.Include.NON_NULL) List<TraversalRound> rounds,
                                      boolean flexibleWithinLevel) {
    }

    public record TraversalRound(Map<Integer, Integer> nodes) {
    }

    public record TraversalBoard(boolean breadthFirst, boolean flexibleWithinLevel, List<Integer> sizes,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<TraversalRound> rounds) {
    }

    public boolean supports(String lessonId) {
        return "tree-dfs".equals(lessonId) || "tree-bfs".equals(lessonId);
    }

    @Transactional
    public IssuedTreeTraversal issue(Authentication auth, String lessonId, String client, String assignmentId, boolean includeNodes) {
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
        var sizes = bfs ? List.of(3, 5, 7) : List.of(7, 7, 7);
        var rounds = unity && includeNodes ? sizes.stream()
                .map(size -> new TraversalRound(TreeWorkTrace.randomizedNodes(
                        IntStream.range(0, size).boxed().collect(Collectors.toSet())))).toList() : null;
        var board = new TraversalBoard(bfs, false, sizes, rounds);
        String id = portal.id();
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = assignmentConfig != null && assignmentConfig.get("timeLimitSeconds") instanceof Number time
                ? time.intValue() : lessonConfig.timeLimitFor("hard");
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, "hard", portal.encode(board), limit));
        return new IssuedTreeTraversal(id, limit, rounds, board.flexibleWithinLevel());
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findById(request.getClientAttemptId().toString())
                .filter(challenge -> userId.equals(challenge.getUserId()) && request.getLessonId().equals(challenge.getLessonId())
                        && Objects.equals(request.getAssignmentId(), challenge.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt duyệt cây không khớp đề máy chủ đã cấp."));
        var board = portal.decode(row.getInputJson(), TraversalBoard.class);
        if (!verifies(board, request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng duyệt cây.");
        }
    }

    static boolean verifies(TraversalBoard board, List<GameplayActionRequest> actions) {
        int required = board.sizes().stream().mapToInt(Integer::intValue).sum();
        if (actions == null || actions.size() != required) return false;
        int offset = 0;
        for (int round = 0; round < board.sizes().size(); round++) {
            int count = board.sizes().get(round);
            var expected = new ArrayList<Integer>();
            if (board.breadthFirst()) IntStream.range(0, count).forEach(expected::add);
            else visit(0, count, round, expected);
            var seen = new HashSet<Integer>();
            for (int step = 0; step < count; step++) {
                var action = actions.get(offset++);
                int slot = action.index();
                int next = expected.get(step);
                if (!"visit".equals(action.action()) || !Objects.equals(action.target(), round)
                        || slot >= count || !seen.add(slot)) return false;
                if (board.flexibleWithinLevel() ? depth(slot) != depth(next) : slot != next) return false;
            }
        }
        return true;
    }

    private static int depth(int slot) {
        return 31 - Integer.numberOfLeadingZeros(slot + 1);
    }

    private static void visit(int slot, int count, int order, List<Integer> result) {
        if (slot >= count) return;
        if (order == 0) result.add(slot);
        visit(2 * slot + 1, count, order, result);
        if (order == 1) result.add(slot);
        visit(2 * slot + 2, count, order, result);
        if (order == 2) result.add(slot);
    }
}
