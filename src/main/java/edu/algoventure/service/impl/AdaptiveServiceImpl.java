package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.RecommendPracticeRequest;
import edu.algoventure.dto.response.PracticeExerciseResponse;
import edu.algoventure.dto.response.PracticeExercisesResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.AdaptiveRecommendation;
import edu.algoventure.model.Algorithm;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AdaptiveRecommendationRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdaptiveService;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.PracticeCatalogService;

import java.time.Instant;
import java.util.*;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class AdaptiveServiceImpl implements AdaptiveService {

    private final PortalService s;
    private final AccountService users;
    private final PracticeCatalogService catalog;
    private final AdaptiveGateway gateway;
    private final GameFeatures features;

    private final AccountRepository accounts;
    private final AlgorithmRepository algorithms;
    private final AssignmentRepository assignments;
    private final CompletionRecordRepository completions;
    private final LearningInteractionRepository interactions;
    private final AdaptiveRecommendationRepository recommendations;
    private final TransactionTemplate transaction;

    public String owner(Authentication auth) {
        return users.byEmail(auth.getName()).id();
    }

    private Algorithm eligibleLesson(String uid, UUID assignmentId, String lessonId) {
        if (!s.catalog().isCurrent(lessonId)) throw new ResourceNotFoundException();
        if (assignmentId != null) {
            var assignment = assignments.findActiveForLearner(assignmentId.toString(), uid, AssignmentStatus.ACTIVE);
            if (assignment.isEmpty() || !((List<?>) s.decode(assignment.get().getLessonIds())).contains(lessonId))
                throw new ResourceNotFoundException();
        }
        var lesson = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED);
        if (lesson.isEmpty()) return null;
        var config = (Map<?, ?>) s.decode(lesson.get().getConfig());
        var prerequisites = (List<?>) config.get("prerequisites");
        var required = new LinkedHashSet<>(LessonPrerequisites.requiredBefore(lessonId));
        if (prerequisites != null) prerequisites.forEach(value -> required.add(value.toString()));
        if (!required.isEmpty()) {
            var rows = completions.findAllByUserIdOrderByLessonIdAscStageAsc(uid);
            var completion = new LessonCompletionSnapshot(s.catalog()::isCurrent);
            rows.forEach(row -> completion.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
            for (String id : required) {
                boolean met = id.startsWith("linked-") ? completion.isComplete(id)
                        : rows.stream().anyMatch(row -> id.equals(row.getLessonId()));
                if (!met) return null;
            }
        }
        return lesson.get();
    }

    public List<PracticeCatalogService.Exercise> eligible(String uid, UUID assignmentId, String lessonId) {
        String requested = normalizedLesson(lessonId);
        var lesson = eligibleLesson(uid, assignmentId, requested);
        if (lesson == null) return List.of();
        return "bubble".equals(requested) ? catalog.all() : reviewStates(requested, lesson.getName(), genericRows(uid, requested));
    }

    @Transactional(readOnly = true)
    public PracticeExercisesResponse exercises(Authentication auth, UUID assignmentId, String lessonId) {
        features.requireEnabled("practice");
        return new PracticeExercisesResponse(eligible(owner(auth), assignmentId, lessonId).stream()
                .map(exercise -> new PracticeExerciseResponse(exercise.getId(), exercise.getVersion(), exercise.getLessonId(),
                        exercise.getKcId(), exercise.getTitle(), exercise.getDescription(), exercise.getDifficulty(),
                        exercise.getInput(), exercise.getQuestionId(), exercise.getCandidateKind(), exercise.getStage(),
                        exercise.getInputSnapshot(), exercise.getAcceptedActions(), exercise.getInputProvenance(), exercise.getInputVerified())).toList());
    }

    /**
     * Recommends an exercise for the learner.
     *
     * <p>The HTTP call to the external AI service ({@link AdaptiveGateway}) is intentionally placed
     * <em>outside</em> any {@code @Transactional} boundary so the database connection is not held
     * open during network I/O. Two separate short transactions bookend the HTTP call:
     * <ol>
     *   <li>{@link #loadRecommendContext} — locks the user row, checks idempotency, loads history
     *       (read transaction, released before HTTP call).</li>
     *   <li>{@link #saveRecommendation} — re-acquires the lock, double-checks idempotency to handle
     *       concurrent duplicate requests, then persists the result (write transaction).</li>
     * </ol>
     */
    public PracticeRecommendationResponse recommend(Authentication auth, RecommendPracticeRequest request) {
        features.requireEnabled("practice");
        features.requireEnabled("adaptive");
        String uid = owner(auth);
        String lessonId = normalizedLesson(request.getLessonId());
        String context = "bubble".equals(lessonId) ? s.encode(s.map("assignmentId", request.getAssignmentId()))
                : s.encode(s.map("assignmentId", request.getAssignmentId(), "lessonId", lessonId));
        String clientRequestId = request.getClientRequestId().toString();

        // Phase 1: load history inside a short read transaction (releases DB connection before HTTP).
        RecommendContext ctx = transaction.execute(status ->
                loadRecommendContext(uid, context, clientRequestId, request.getAssignmentId(), lessonId));

        // Early return if this clientRequestId was already processed (idempotency).
        if (ctx.getCachedResponse() != null) {
            return ctx.getCachedResponse();
        }

        // Phase 2: call external AI service — no DB connection held here.
        AdaptiveGateway.Result result;
        if (ctx.getHistory().isEmpty() && !"bubble".equals(lessonId))
            result = AdaptiveGateway.unavailable("insufficient_history", "no_verified_observations");
        else if (ctx.getExercises().isEmpty())
            result = AdaptiveGateway.unavailable("model_not_ready", "no_eligible_exercises");
        else if (ctx.getHistory().isEmpty())
            result = AdaptiveGateway.unavailable("insufficient_history", "no_observations");
        else
            result = gateway.recommend(new AdaptiveGateway.Request(1, target(lessonId), encoding(lessonId), ctx.getHistory(),
                    ctx.getExercises().stream()
                            .map(e -> new AdaptiveGateway.Candidate(e.getId(), e.getQuestionId(), e.getKcId()))
                            .toList(), lessonId));

        String id = s.id();
        boolean ready = "ready".equals(result.getStatus());
        var response = new PracticeRecommendationResponse(id, result.getStatus(), ready ? result.getExerciseId() : null,
                ready ? result.getPredictedCorrectness() : null, result.getModelVersion(), result.getPolicyVersion(),
                result.getReasonCode(), target(lessonId), ctx.getHistory().size(), result.getHistoryUsed(),
                result.getHistorySkipped(), lessonId, encoding(lessonId),
                "bubble".equals(lessonId) ? "playable_exercise" : "review_state", result.getTestOnly());

        // Phase 3: persist result inside a separate write transaction.
        return transaction.execute(status -> saveRecommendation(uid, clientRequestId, context, id, response, lessonId));
    }

    /**
     * Phase 1 data carrier — immutable snapshot of everything needed before the HTTP call.
     */
    @Getter
    @AllArgsConstructor
    private static class RecommendContext {
        private final PracticeRecommendationResponse cachedResponse;
        private final List<PracticeCatalogService.Exercise> exercises;
        private final List<AdaptiveGateway.Observation> history;
    }

    /**
     * Acquires the per-user serialization lock, checks idempotency, and loads history.
     * Returns immediately with a non-null {@code cachedResponse} when the request was already
     * processed; otherwise returns the exercises and history needed for the AI call.
     */
    private RecommendContext loadRecommendContext(String uid, String context, String clientRequestId, UUID assignmentId, String lessonId) {
        // Serialize concurrent requests for the same user (FOR UPDATE on learner profile row).
        accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);

        var old = recommendations.findByUserIdAndClientRequestId(uid, clientRequestId);
        if (old.isPresent()) {
            if (!old.get().getContextJson().equals(context))
                throw ApplicationException.resourceConflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
            return new RecommendContext(s.decode(old.get().getResponseJson(), PracticeRecommendationResponse.class), List.of(), List.of());
        }

        var lesson = eligibleLesson(uid, assignmentId, lessonId);
        var generic = "bubble".equals(lessonId) || lesson == null ? List.<JsonNode>of() : genericRows(uid, lessonId);
        var exercises = lesson == null ? List.<PracticeCatalogService.Exercise>of()
                : "bubble".equals(lessonId) ? catalog.all() : reviewStates(lessonId, lesson.getName(), generic);
        if (exercises.size() > 1) {
            String lastExercise = recommendations.findTop5ByUserIdOrderByCreatedAtDescIdDesc(uid).stream()
                    .filter(record -> Objects.equals(((Map<?, ?>) s.decode(record.getContextJson())).get("assignmentId"),
                            Objects.toString(assignmentId, null)))
                    .map(record -> (Map<?, ?>) s.decode(record.getResponseJson()))
                    .filter(response -> "ready".equals(response.get("status")))
                    .filter(response -> lessonId.equals(Objects.toString(response.get("lessonId"), "bubble")))
                    .map(response -> Objects.toString(response.get("exerciseId"), ""))
                    .findFirst().orElse(null);
            if (lastExercise != null) {
                String excluded = lastExercise;
                exercises = exercises.stream().filter(exercise -> !exercise.getId().equals(excluded)).toList();
            }
        }

        if (!"bubble".equals(lessonId)) {
            var history = generic.stream().map(row -> new AdaptiveGateway.Observation(row.path("questionId").asText(),
                    row.path("kcId").asText(), row.path("correct").asBoolean() ? 1 : 0)).toList();
            return new RecommendContext(null, exercises, history);
        }
        // Arrival order is deterministic across offline attempts; sequence orders decisions within each upload.
        var rows = new ArrayList<>(interactions.findRecentBubbleEvaluations(uid, PageRequest.of(0, 2000)));
        Collections.reverse(rows);
        var history = new ArrayList<AdaptiveGateway.Observation>();
        for (var row : rows) {
            var e = (Map<?, ?>) s.decode(row);
            if (!Boolean.TRUE.equals(e.get("firstResponse"))) continue;
            var before = (Map<?, ?>) e.get("before");
            var items = ((List<?>) before.get("items")).stream()
                    .map(o -> {
                        var item = (Map<?, ?>) o;
                        return new BubbleTrace.Item(((Number) item.get("id")).intValue(), ((Number) item.get("value")).intValue());
                    })
                    .toList();
            var snapshot = new BubbleTrace.Snapshot(items,
                    ((Number) before.get("pair")).intValue(),
                    ((Number) before.get("end")).intValue(),
                    ((Number) before.get("pass")).intValue());
            history.add(new AdaptiveGateway.Observation(
                    PracticeCatalogService.questionId(snapshot),
                    BubbleTrace.KNOWLEDGE_COMPONENT,
                    Boolean.TRUE.equals(e.get("correct")) ? 1 : 0));
        }

        return new RecommendContext(null, exercises, history);
    }

    /**
     * Persists the AI result. Re-acquires the serialization lock and performs a double-check on
     * idempotency to handle the race where two concurrent requests both passed Phase 1 before either
     * could write.
     */
    private PracticeRecommendationResponse saveRecommendation(String uid, String clientRequestId, String context,
                                                              String id, PracticeRecommendationResponse response, String lessonId) {
        features.requireEnabled("practice");
        features.requireEnabled("adaptive");
        // Re-acquire lock before writing to prevent duplicate inserts under concurrency.
        accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
        var existing = recommendations.findByUserIdAndClientRequestId(uid, clientRequestId);
        if (existing.isPresent()) {
            if (!existing.get().getContextJson().equals(context))
                throw ApplicationException.resourceConflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
            return s.decode(existing.get().getResponseJson(), PracticeRecommendationResponse.class);
        }
        Object assignmentId = ((Map<?, ?>) s.decode(context)).get("assignmentId");
        if (assignmentId != null) s.learnerAssignment(uid, assignmentId.toString(), lessonId);
        recommendations.save(new AdaptiveRecommendation(id, uid, clientRequestId, context, s.encode(response), Instant.now()));
        return response;
    }

    private List<JsonNode> genericRows(String uid, String lessonId) {
        var rows = new ArrayList<>(interactions.findRecentEvaluations(uid, lessonId, PageRequest.of(0, 2000)));
        Collections.reverse(rows);
        return rows.stream().map(row -> s.decode(row, JsonNode.class))
                .filter(row -> row.path("serverVerified").asBoolean(false) && row.path("firstResponse").asBoolean(false)
                        && row.path("correct").isBoolean() && lessonId.equals(row.path("lessonId").asText())
                        && "game-state-v1".equals(row.path("encodingVersion").asText())
                        && "next_action".equals(row.path("predictionTarget").asText())
                        && (lessonId + ".next_action.v1").equals(row.path("kcId").asText())
                        && row.path("questionId").asText().matches("game-state-v1:[0-9a-f]{64}"))
                .toList();
    }

    private List<PracticeCatalogService.Exercise> reviewStates(String lessonId, String name, List<JsonNode> history) {
        var states = new LinkedHashMap<String, PracticeCatalogService.Exercise>();
        for (int i = history.size() - 1; i >= 0 && states.size() < 100; i--) {
            var row = history.get(i);
            if (!row.path("inputSnapshot").isObject() || !row.path("acceptedActions").isArray()) continue;
            states.putIfAbsent(row.path("questionId").asText(), PracticeCatalogService.Exercise.reviewState(lessonId, name, row));
        }
        return List.copyOf(states.values());
    }

    private static String normalizedLesson(String lessonId) {
        return lessonId == null ? "bubble" : lessonId;
    }

    private static String encoding(String lessonId) {
        return "bubble".equals(lessonId) ? "bubble-board-v1" : "game-state-v1";
    }

    private static String target(String lessonId) {
        return "bubble".equals(lessonId) ? "first_swap_opportunity" : "next_action";
    }
}
