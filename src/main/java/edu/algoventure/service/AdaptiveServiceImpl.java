package edu.algoventure.service;

import edu.algoventure.exception.ApiException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.BubbleTrace;
import edu.algoventure.model.PracticeCatalog;
import edu.algoventure.repository.AdaptiveRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.service.PortalService;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdaptiveDtos.*;

@org.springframework.stereotype.Service
public class AdaptiveServiceImpl implements AdaptiveService {
  private final AdaptiveRepository repository;
  private final PortalService s;
  private final UserRepository users;
  private final PracticeCatalog catalog;
  private final AdaptiveGateway gateway;

  public AdaptiveServiceImpl(PortalService s, UserRepository users, PracticeCatalog catalog, AdaptiveGateway gateway, AdaptiveRepository repository) {
    this.repository = repository;
    this.s = s;
    this.users = users;
    this.catalog = catalog;
    this.gateway = gateway;
  }

  public String owner(Authentication auth) { return users.byEmail(auth.getName()).id(); }

  public List<PracticeCatalog.Exercise> eligible(String uid, UUID assignmentId) {
    if (assignmentId != null) {
      var assignments = repository.findEligible(assignmentId.toString(), uid);
      if (assignments.isEmpty() || !((List<?>) s.decode((String) assignments.getFirst().get("lesson_ids"))).contains("bubble"))
        throw ApiException.missing();
    }
    // Bubble is foundation-first and has no built-in prerequisites; respect admin additions.
    var lessons = repository.findEligible2();
    if (lessons.isEmpty()) return List.of();
    var config = (Map<?, ?>) s.decode((String) lessons.getFirst().get("config"));
    var prerequisites = (List<?>) config.get("prerequisites");
    if (prerequisites != null)
      for (Object id : prerequisites)
        if (repository.findEligible3(Integer.class, uid, id) == 0) return List.of();
    return catalog.all();
  }

  @Transactional(readOnly = true)
  public Object exercises(Authentication auth, UUID assignmentId) {
    return s.map("exercises", eligible(owner(auth), assignmentId));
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
  public Object recommend(Authentication auth, Recommend request) {
    String uid = owner(auth);
    String context = s.encode(s.map("assignmentId", request.assignmentId()));
    String clientRequestId = request.clientRequestId().toString();

    // Phase 1: load history inside a short read transaction (releases DB connection before HTTP).
    RecommendContext ctx = loadRecommendContext(uid, context, clientRequestId, request.assignmentId());

    // Early return if this clientRequestId was already processed (idempotency).
    if (ctx.cachedResponse() != null) {
      return ctx.cachedResponse();
    }

    // Phase 2: call external AI service — no DB connection held here.
    AdaptiveGateway.Result result;
    if (ctx.exercises().isEmpty())
      result = AdaptiveGateway.unavailable("model_not_ready", "no_eligible_exercises");
    else if (ctx.history().isEmpty())
      result = AdaptiveGateway.unavailable("insufficient_history", "no_observations");
    else
      result = gateway.recommend(new AdaptiveGateway.Request(1, ctx.history(),
          ctx.exercises().stream()
              .map(e -> new AdaptiveGateway.Candidate(e.id(), e.questionId(), e.kcId()))
              .toList()));

    String id = s.id();
    var response = s.map(
        "id", id,
        "status", result.status(),
        "exerciseId", result.status().equals("ready") ? result.exerciseId() : null,
        "predictedCorrectness", result.status().equals("ready") ? result.predictedCorrectness() : null,
        "modelVersion", result.modelVersion(),
        "policyVersion", result.policyVersion(),
        "reasonCode", result.reasonCode(),
        "predictionTarget", "first_swap_opportunity",
        "observationCount", ctx.history().size(),
        "historyUsed", result.historyUsed(),
        "historySkipped", result.historySkipped());

    // Phase 3: persist result inside a separate write transaction.
    return saveRecommendation(uid, clientRequestId, context, id, response);
  }

  /** Phase 1 data carrier — immutable snapshot of everything needed before the HTTP call. */
  private record RecommendContext(
      Object cachedResponse,
      List<PracticeCatalog.Exercise> exercises,
      List<AdaptiveGateway.Observation> history) {}

  /**
   * Acquires the per-user serialization lock, checks idempotency, and loads history.
   * Returns immediately with a non-null {@code cachedResponse} when the request was already
   * processed; otherwise returns the exercises and history needed for the AI call.
   */
  @Transactional(readOnly = true)
  RecommendContext loadRecommendContext(String uid, String context, String clientRequestId, UUID assignmentId) {
    // Serialize concurrent requests for the same user (FOR UPDATE on learner profile row).
    repository.findRecommend(uid);

    var old = repository.findRecommend2(uid, clientRequestId);
    if (!old.isEmpty()) {
      if (!old.getFirst().get("context_json").equals(context))
        throw LearningLogService.conflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
      return new RecommendContext(s.decode((String) old.getFirst().get("response_json")), List.of(), List.of());
    }

    var exercises = eligible(uid, assignmentId);

    // Arrival order is deterministic across offline attempts; sequence orders decisions within each upload.
    var rows = repository.findRecommend3(uid);
    Collections.reverse(rows);
    var history = new ArrayList<AdaptiveGateway.Observation>();
    for (var row : rows) {
      var e = (Map<?, ?>) s.decode((String) row.get("evaluation"));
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
          PracticeCatalog.questionId(snapshot),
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
  @Transactional
  Object saveRecommendation(String uid, String clientRequestId, String context, String id, Map<String, Object> response) {
    // Re-acquire lock before writing to prevent duplicate inserts under concurrency.
    repository.findRecommend(uid);
    var existing = repository.findRecommend2(uid, clientRequestId);
    if (!existing.isEmpty()) {
      if (!existing.getFirst().get("context_json").equals(context))
        throw LearningLogService.conflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
      return s.decode((String) existing.getFirst().get("response_json"));
    }
    repository.updateRecommend(id, uid, clientRequestId, context, s.encode(response));
    return response;
  }
}
