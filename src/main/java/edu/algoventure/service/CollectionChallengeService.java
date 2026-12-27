package edu.algoventure.service;

import edu.algoventure.service.impl.MapDifficultyAccess;
import edu.algoventure.service.impl.CollectionPracticeService;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
import edu.algoventure.domain.game.CollectionMixedTrace;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.CollectionChallengeResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LearningInteractionId;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionChallengeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final MapDifficultyAccess difficultyAccess;
    private final CollectionPracticeService practice;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final MapExerciseCatalog mapExercises;
    private final LearningAttemptRepository attempts;
    private final LearningInteractionRepository interactions;

    @Transactional
    public CollectionChallengeResponse issue(Authentication auth, String lessonId, String assignmentId, String requestedDifficulty,
                                             boolean positioning, boolean ordering, int rulesVersion, String exerciseId, UUID clientRequestId) {
        if (!CollectionTrace.supports(lessonId)) throw new ResourceNotFoundException();
        if (rulesVersion != CollectionTrace.SINGLE_PEEK_VERSION && rulesVersion != CollectionTrace.DRAIN_PEEK_VERSION)
            throw ApplicationException.validationFailed("Phiên bản bài Stack/Queue không được hỗ trợ.");
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        String userId = accounts.idByEmail(auth.getName());
        var request = issuance.open(userId, lessonId, assignmentId, 1, exerciseId, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), JsonNode.class);
            var goal = deck.hasNonNull("goal") ? portal.decode(deck.get("goal").toString(), CollectionMixedTrace.Goal.class) : null;
            Integer version = deck.hasNonNull("collectionRulesVersion") ? deck.get("collectionRulesVersion").intValue() : null;
            return new CollectionChallengeResponse(id, SortOrder.values(deck), previous.getDifficulty(),
                    previous.getTimeLimitSeconds(), goal, deck.path("sortOrder").textValue(), version, request.elapsedSinceIssueMs());
        }
        var config = request.config();
        GameDifficulty difficulty;
        if (assignmentId != null) difficulty = assignedDifficulty(lessonId, config);
        else if (CollectionTrace.singleOperation(lessonId)) difficulty = GameDifficulty.EASY;
        else {
            var minimum = GameDifficulty.valueOf(algorithm.getDifficulty().name());
            var requested = requestedDifficulty == null ? minimum : GameDifficulty.fromValue(requestedDifficulty);
            difficulty = requested;
            difficultyAccess.require(userId, algorithm, difficulty);
        }
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int timeLimit = LessonConfiguration.assignmentTimeLimit(config).orElse(lessonConfig.timeLimitFor(difficulty.value()));
        boolean mixed = CollectionMixedTrace.supports(lessonId);
        var selected = MapExerciseCatalog.isMapExercise(exerciseId)
                ? mapExercises.require(userId, lessonId, difficulty.ordinal(), assignmentId, exerciseId, lessonConfig) : null;
        if (selected != null && (mixed ? !ordering : rulesVersion != CollectionTrace.DRAIN_PEEK_VERSION))
            throw new ResourceNotFoundException();
        List<Integer> input = selected != null ? SortOrder.values(selected)
                : exerciseId != null ? practice.reviewInput(userId, lessonId, assignmentId, exerciseId)
                : config != null && CollectionTrace.supportsCustomInput(lessonId) && config.get("input") instanceof List<?> values
                ? values.stream().map(value -> ((Number) value).intValue()).toList() : createInput(difficulty);
        String sortOrder = selected != null ? selected.path("sortOrder").textValue()
                : ordering && mixed ? SortOrder.resolve("random") : null;
        if (sortOrder != null) {
            boolean queue = "queue-mixed".equals(lessonId);
            if (selected != null && CollectionMixedTrace.inOrder(queue, input, sortOrder))
                throw new IllegalStateException("Map exercise is already sorted: " + exerciseId);
            while (CollectionMixedTrace.inOrder(queue, input, sortOrder)) input = createInput(difficulty);
        }
        var goal = positioning && mixed && sortOrder == null && difficulty != GameDifficulty.HARD
                ? newGoal(lessonId, difficulty) : null;
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("input", input);
        if (exerciseId != null) snapshot.put("exerciseId", exerciseId);
        Integer collectionVersion = null;
        if (mixed) snapshot.put("difficulty", difficulty.value());
        else {
            collectionVersion = lessonId.endsWith("-peek") ? rulesVersion : CollectionTrace.SINGLE_PEEK_VERSION;
            snapshot.put("collectionRulesVersion", collectionVersion);
        }
        if (goal != null) snapshot.put("goal", goal);
        if (sortOrder != null) snapshot.put("sortOrder", sortOrder);
        challenges.saveAndFlush(new GameChallenge(id, userId, lessonId, assignmentId, difficulty.value(), portal.encode(snapshot), timeLimit,
                selected == null ? null : exerciseId));
        return new CollectionChallengeResponse(id, input, difficulty.value(), timeLimit, goal, sortOrder, collectionVersion, null);
    }

    private CollectionMixedTrace.Goal newGoal(String lesson, GameDifficulty difficulty) {
        int size = CollectionMixedTrace.inputSize(difficulty);
        int card = RANDOM.nextInt(size);
        int positions = card == size - 1 ? size : size - 1;
        var valid = IntStream.range(0, positions).mapToObj(position -> new CollectionMixedTrace.Goal(card, position))
                .filter(goal -> CollectionMixedTrace.validGoal("queue-mixed".equals(lesson), difficulty, goal)).toList();
        return valid.get(RANDOM.nextInt(valid.size()));
    }

    static GameDifficulty assignedDifficulty(String lessonId, Map<String, Object> config) {
        if (CollectionTrace.singleOperation(lessonId)) return GameDifficulty.EASY;
        return config == null ? GameDifficulty.HARD
                : GameDifficulty.fromValue(Objects.toString(config.get("difficulty"), "easy"));
    }

    static List<Integer> createInput(GameDifficulty difficulty) {
        int size = CollectionMixedTrace.inputSize(difficulty);
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        return List.copyOf(pool.subList(0, size));
    }

    public GameDifficulty verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt Stack/Queue không khớp đề máy chủ đã cấp."));
        var actions = request.getActions();
        var difficulty = GameDifficulty.fromValue(challenge.getDifficulty());
        var snapshot = portal.decode(challenge.getInputJson(), JsonNode.class);
        boolean complete;
        if (CollectionMixedTrace.supports(challenge.getLessonId()) && (snapshot.hasNonNull("goal") || snapshot.hasNonNull("sortOrder"))) {
            complete = verifiedGameplayLog(userId, request, challenge);
        } else if (CollectionMixedTrace.supports(challenge.getLessonId())) {
            var values = new ArrayList<Integer>();
            snapshot.path("input").forEach(value -> values.add(value.intValue()));
            complete = CollectionMixedTrace.validInput(values, difficulty)
                    && CollectionMixedTrace.solution(challenge.getLessonId(), difficulty, values).equals(actions);
        } else {
            int size = snapshot.isArray() ? snapshot.size() : snapshot.path("input").size();
            complete = CollectionTrace.verifies(challenge.getLessonId(), size, actions, snapshot.path("collectionRulesVersion").asInt());
        }
        if (!complete) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài Stack/Queue.");
        }
        return difficulty;
    }

    private boolean verifiedGameplayLog(String userId, CompleteLessonRequest request, GameChallenge challenge) {
        String id = challenge.getId();
        var attempt = attempts.findById(new LearningAttemptId(userId, id))
                .filter(row -> row.getStatus() == AttemptStatus.COMPLETED && challenge.getLessonId().equals(row.getLessonId()))
                .orElse(null);
        if (attempt == null) return false;
        var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
        if (request.getStage() != 1 || metadata.path("stage").asInt() != 1
                || !id.equals(metadata.path("serverChallengeId").asText())
                || !"gameplay-v1".equals(metadata.path("engineVersion").asText())
                || !challenge.getDifficulty().equals(metadata.path("difficulty").asText())
                || !Objects.equals(challenge.getAssignmentId(), metadata.path("assignmentId").asText(null))) return false;
        return interactions.findById(new LearningInteractionId(userId, id, attempt.getEventCount()))
                .filter(event -> "completed".equals(event.getKind()))
                .map(event -> portal.decode(event.getEvaluation(), JsonNode.class).path("completionVerified").asBoolean())
                .orElse(false);
    }
}
