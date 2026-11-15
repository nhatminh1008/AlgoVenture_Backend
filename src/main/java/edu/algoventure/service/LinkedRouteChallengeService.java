package edu.algoventure.service;

import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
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
public class LinkedRouteChallengeService {
    private static final List<Integer> VALUES = List.of(8, 3, 6, 1, 2, 5, 9);
    private static final List<List<Integer>> SEARCH = List.of(
            List.of(8, 3, 6, 1, 2), List.of(8, 3, 5, 6, 1, 2), List.of(8, 3, 5, 9, 6, 1, 2));
    private static final int TARGET = 6;
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedLinkedRoute(String clientAttemptId) {
    }

    public record Route(int stage, List<Integer> values, Integer target) {
    }

    public boolean supports(String lessonId) {
        return "linked-traversal".equals(lessonId) || "linked-search".equals(lessonId) || LinkedStructureTrace.supports(lessonId);
    }

    @Transactional
    public IssuedLinkedRoute issue(Authentication auth, String lessonId, int stage, String assignmentId) {
        if (!supports(lessonId) || algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty()) {
            throw new ResourceNotFoundException();
        }
        if (stage < 1 || stage > 3)
            throw ApplicationException.validationFailed("Chặng danh sách liên kết không hợp lệ.");
        String userId = accounts.byEmail(auth.getName()).id();
        if (assignmentId != null) portal.learnerAssignment(userId, assignmentId, lessonId);
        Route route = switch (lessonId) {
            case "linked-search" -> new Route(stage, SEARCH.get(stage - 1), TARGET);
            case "linked-traversal" -> new Route(stage, VALUES.subList(0, stage + 4), null);
            default -> new Route(stage, List.of(), null);
        };
        String id = portal.id();
        String difficulty = switch (stage) {
            case 1 -> "easy";
            case 2 -> "medium";
            default -> "hard";
        };
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty, portal.encode(route)));
        return new IssuedLinkedRoute(id);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findById(request.getClientAttemptId().toString())
                .filter(challenge -> userId.equals(challenge.getUserId()) && request.getLessonId().equals(challenge.getLessonId())
                        && Objects.equals(request.getAssignmentId(), challenge.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt chơi không khớp đề danh sách liên kết."));
        Route route = portal.decode(row.getInputJson(), Route.class);
        boolean won = LinkedStructureTrace.supports(row.getLessonId())
                ? LinkedStructureTrace.verifies(row.getLessonId(), route.stage(), request.getActions())
                : verifies(route, request.getActions());
        if (route.stage() != request.getStage() || !won) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành chặng danh sách liên kết.");
        }
    }

    private boolean verifies(Route route, List<GameplayActionRequest> actions) {
        boolean search = route.target() != null;
        int endpoint = search ? route.values().indexOf(route.target()) : route.values().size() - 1;
        int visits = endpoint + 1;
        if (actions == null || actions.size() != visits + (search ? 1 : 0)) return false;
        for (int i = 0; i < visits; i++) {
            if (!matches(actions.get(i), "visit", i)) return false;
        }
        return !search || matches(actions.get(visits), "claim", endpoint);
    }

    private boolean matches(GameplayActionRequest step, String action, int index) {
        return action.equals(step.action()) && step.index() == index && step.target() == null;
    }
}
