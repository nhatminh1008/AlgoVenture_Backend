package edu.algoventure.service.impl;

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
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AdaptiveRecommendationRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.repository.LessonCompletionRepository;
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
  private final LessonCompletionRepository completions;
  private final LearningInteractionRepository interactions;
  private final AdaptiveRecommendationRepository recommendations;
  private final TransactionTemplate transaction;

  public String owner(Authentication auth) { return users.byEmail(auth.getName()).id(); }

  public List<PracticeCatalogService.Exercise> eligible(String uid, UUID assignmentId) {
    if (assignmentId != null) {
      var assignment = assignments.findActiveForLearner(assignmentId.toString(), uid, AssignmentStatus.ACTIVE);
      if (assignment.isEmpty() || !((List<?>) s.decode(assignment.get().getLessonIds())).contains("bubble"))
        throw new ResourceNotFoundException();
    }
    // Bubble is foundation-first and has no built-in prerequisites; respect admin additions.
    var lesson = algorithms.findByIdAndStatus("bubble", AlgorithmStatus.PUBLISHED);
    if (lesson.isEmpty()) return List.of();
    var config = (Map<?, ?>) s.decode(lesson.get().getConfig());
    var prerequisites = (List<?>) config.get("prerequisites");
    if (prerequisites != null && !prerequisites.isEmpty()) {
      var rows = completions.findAllByUserIdOrderByLessonIdAscStageAsc(uid);
      var completion = new LessonCompletionSnapshot(s.catalog()::isCurrent);
      rows.forEach(row -> completion.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
      for (Object prerequisite : prerequisites) {
        String id = (String) prerequisite;
        boolean met = id.startsWith("linked-") ? completion.isComplete(id)
            : rows.stream().anyMatch(row -> id.equals(row.getLessonId()));
        if (!met) return List.of();
      }
    }
    return catalog.all();
  }

  @Transactional(readOnly = true)
  public PracticeExercisesResponse exercises(Authentication auth, UUID assignmentId) {
    features.requireEnabled("practice");
    return new PracticeExercisesResponse(eligible(owner(auth), assignmentId).stream()
        .map(exercise -> new PracticeExerciseResponse(exercise.getId(), exercise.getVersion(), exercise.getLessonId(),
            exercise.getKcId(), exercise.getTitle(), exercise.getDescription(), exercise.getDifficulty(),
            exercise.getInput(), exercise.getQuestionId())).toList());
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
    String context = s.encode(s.map("assignmentId", request.getAssignmentId()));
    String clientRequestId = request.getClientRequestId().toString();

    // Phase 1: load history inside a short read transaction (releases DB connection before HTTP).
    RecommendContext ctx = transaction.execute(status ->
        loadRecommendContext(uid, context, clientRequestId, request.getAssignmentId()));

    // Early return if this clientRequestId was already processed (idempotency).
    if (ctx.getCachedResponse() != null) {
      return ctx.getCachedResponse();
    }

    // Phase 2: call external AI service — no DB connection held here.
    AdaptiveGateway.Result result;
    if (ctx.getExercises().isEmpty())
      result = AdaptiveGateway.unavailable("model_not_ready", "no_eligible_exercises");
    else if (ctx.getHistory().isEmpty())
      result = AdaptiveGateway.unavailable("insufficient_history", "no_observations");
    else
      result = gateway.recommend(new AdaptiveGateway.Request(1, "first_swap_opportunity", "bubble-board-v1", ctx.getHistory(),
          ctx.getExercises().stream()
              .map(e -> new AdaptiveGateway.Candidate(e.getId(), e.getQuestionId(), e.getKcId()))
              .toList()));

    String id = s.id();
    boolean ready = "ready".equals(result.getStatus());
    var response = new PracticeRecommendationResponse(id, result.getStatus(), ready ? result.getExerciseId() : null,
        ready ? result.getPredictedCorrectness() : null, result.getModelVersion(), result.getPolicyVersion(),
        result.getReasonCode(), "first_swap_opportunity", ctx.getHistory().size(), result.getHistoryUsed(),
        result.getHistorySkipped());

    // Phase 3: persist result inside a separate write transaction.
    return transaction.execute(status -> saveRecommendation(uid, clientRequestId, context, id, response));
  }

  /** Phase 1 data carrier — immutable snapshot of everything needed before the HTTP call. */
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
  private RecommendContext loadRecommendContext(String uid, String context, String clientRequestId, UUID assignmentId) {
    // Serialize concurrent requests for the same user (FOR UPDATE on learner profile row).
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);

    var old = recommendations.findByUserIdAndClientRequestId(uid, clientRequestId);
    if (old.isPresent()) {
      if (!old.get().getContextJson().equals(context))
        throw ApplicationException.resourceConflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
      return new RecommendContext(s.decode(old.get().getResponseJson(), PracticeRecommendationResponse.class), List.of(), List.of());
    }

    var exercises = eligible(uid, assignmentId);
    if (exercises.size() > 1) {
      String lastExercise = recommendations.findTop5ByUserIdOrderByCreatedAtDescIdDesc(uid).stream()
          .filter(record -> Objects.equals(((Map<?, ?>) s.decode(record.getContextJson())).get("assignmentId"),
              Objects.toString(assignmentId, null)))
          .map(record -> (Map<?, ?>) s.decode(record.getResponseJson()))
          .filter(response -> "ready".equals(response.get("status")))
          .map(response -> Objects.toString(response.get("exerciseId"), ""))
          .findFirst().orElse(null);
      if (lastExercise != null) {
        String excluded = lastExercise;
        exercises = exercises.stream().filter(exercise -> !exercise.getId().equals(excluded)).toList();
      }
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
          .map(o -> { var item = (Map<?, ?>) o;
            return new BubbleTrace.Item(((Number) item.get("id")).intValue(), ((Number) item.get("value")).intValue()); })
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
      String id, PracticeRecommendationResponse response) {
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
    if (assignmentId != null) s.learnerAssignment(uid, assignmentId.toString(), "bubble");
    recommendations.save(new AdaptiveRecommendation(id, uid, clientRequestId, context, s.encode(response), Instant.now()));
    return response;
  }
}
