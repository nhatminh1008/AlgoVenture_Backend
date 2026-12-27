package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.CompletionRecordRepository;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.Objects;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LinkedRouteChallengeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final List<Integer> VALUES = List.of(8, 3, 6, 1, 2, 5, 9);
    private static final List<List<Integer>> LEGACY_SEARCH = List.of(
            List.of(8, 3, 6, 1, 2), List.of(8, 3, 5, 6, 1, 2), List.of(8, 3, 5, 9, 6, 1, 2));
    private static final int LEGACY_TARGET = 6;
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final MapExerciseCatalog mapExercises;
    private final CompletionRecordRepository completions;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IssuedLinkedRoute(String clientAttemptId, int timeLimitSeconds, List<Integer> input, Integer target,
                                    List<Integer> supply, Long elapsedSinceIssueMs) {
    }

    public record Route(int stage, List<Integer> values, Integer target,
                        @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> supply) {
    }

    public boolean supports(String lessonId) {
        return "linked-traversal".equals(lessonId) || "linked-search".equals(lessonId) || LinkedStructureTrace.supports(lessonId);
    }

    @Transactional
    public IssuedLinkedRoute issue(Authentication auth, String lessonId, int stage, String assignmentId, boolean randomInput,
                                  String exerciseId, UUID clientRequestId) {
        if (!supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        if (stage < 1 || stage > 3)
            throw ApplicationException.validationFailed("Chặng danh sách liên kết không hợp lệ.");
        String userId = accounts.idByEmail(auth.getName());
        var request = issuance.open(userId, lessonId, assignmentId, stage, exerciseId, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var route = portal.decode(previous.getInputJson(), Route.class);
            if (route.stage() != stage)
                throw ApplicationException.resourceConflict("Mã yêu cầu đã dùng cho chặng khác.");
            return response(id, previous.getTimeLimitSeconds(), route, randomInput, request.elapsedSinceIssueMs());
        }
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        var selected = exerciseId == null ? null : mapExercises.require(userId, lessonId, stage - 1, assignmentId, exerciseId, lessonConfig);
        if (selected != null && (!randomInput || (stage > 1 && completions.findAllByUserIdOrderByLessonIdAscStageAsc(userId)
                .stream().noneMatch(win -> lessonId.equals(win.getLessonId()) && win.getAssignmentId() == null
                        && win.isAwardRecorded() && win.getStage() == stage - 1))))
            throw new ResourceNotFoundException();
        Route route = selected != null ? portal.decode(selected.toString(), Route.class) : randomInput ? randomRoute(lessonId, stage) : switch (lessonId) {
            case "linked-search" -> new Route(stage, LEGACY_SEARCH.get(stage - 1), LEGACY_TARGET, null);
            case "linked-traversal" -> new Route(stage, VALUES.subList(0, stage + 4), null, null);
            default -> new Route(stage, List.of(), null, null);
        };
        String difficulty = switch (stage) {
            case 1 -> "easy";
            case 2 -> "medium";
            default -> "hard";
        };
        int limit = LessonConfiguration.assignmentTimeLimit(request.config()).orElse(lessonConfig.timeLimitFor(difficulty));
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty, portal.encode(route), limit, exerciseId));
        return response(id, limit, route, randomInput, null);
    }

    private IssuedLinkedRoute response(String id, int limit, Route route, boolean randomInput, Long elapsed) {
        return new IssuedLinkedRoute(id, limit, randomInput ? route.values() : null,
                randomInput ? route.target() : null, randomInput ? route.supply() : null, elapsed);
    }

    private Route randomRoute(String lessonId, int stage) {
        var shape = LinkedStructureTrace.supports(lessonId) ? LinkedStructureTrace.preset(lessonId, stage) : null;
        int count = shape == null ? stage + 4 : shape.values().size();
        int supplyCount = shape == null ? 0 : shape.supply().size();
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 99).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        var values = List.copyOf(pool.subList(0, count));
        var supply = supplyCount == 0 ? null : List.copyOf(pool.subList(count, count + supplyCount));
        return new Route(stage, values, "linked-search".equals(lessonId) ? values.get(RANDOM.nextInt(count)) : null, supply);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt chơi không khớp đề danh sách liên kết."));
        Route route = portal.decode(row.getInputJson(), Route.class);
        boolean won = LinkedStructureTrace.supports(row.getLessonId())
                ? LinkedStructureTrace.verifies(row.getLessonId(), route.stage(),
                    route.values().isEmpty() ? null : new LinkedStructureTrace.Deck(route.values(), Objects.requireNonNullElse(route.supply(), List.of())),
                    request.getActions())
                : verifies(route, request.getActions());
        if (route.stage() != request.getStage() || !won) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành chặng danh sách liên kết.");
        }
    }

    private boolean verifies(Route route, List<GameplayActionRequest> actions) {
        boolean search = route.target() != null;
        int endpoint = search ? route.values().indexOf(route.target()) : route.values().size() - 1;
        int visits = endpoint + 1;
        if (endpoint < 0 || actions == null || actions.size() != visits + (search ? 1 : 0)) return false;
        for (int i = 0; i < visits; i++) {
            if (!matches(actions.get(i), "visit", i)) return false;
        }
        return !search || matches(actions.get(visits), "claim", endpoint);
    }

    private boolean matches(GameplayActionRequest step, String action, int index) {
        return action.equals(step.action()) && step.index() == index && step.target() == null;
    }
}
