package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.bubble.BubblePracticeFocus;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.RecommendPracticeRequest;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.dto.response.PracticeExerciseResponse;
import edu.algoventure.dto.response.PracticeExercisesResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;
import edu.algoventure.dto.response.KnowledgeStateResponse;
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

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import jakarta.annotation.PostConstruct;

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
  private final TopicEntryService topicEntries;

  @Value("${app.ai.bubble-feature-model-enabled:false}")
  private boolean bubbleFeatureModelEnabled;

  @Value("${app.ai.bubble-history-scope:all_verified_bubble}")
  private String bubbleHistoryScope = "all_verified_bubble";

  @PostConstruct
  void validateHistoryScope() {
    if (!Set.of("minigame", "all_verified_bubble").contains(bubbleHistoryScope))
      throw new IllegalArgumentException("app.ai.bubble-history-scope must be minigame or all_verified_bubble");
  }

  private String bubbleHistoryScope() {
    return bubbleFeatureModelEnabled ? "minigame" : bubbleHistoryScope;
  }

    public String owner(Authentication auth) {
        return users.idByEmail(auth.getName());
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
    if (assignmentId != null) return lesson.get();
    var config = (Map<?, ?>) s.decode(lesson.get().getConfig());
    var prerequisites = (List<?>) config.get("prerequisites");
    var required = new LinkedHashSet<>(LessonPrerequisites.requiredBefore(lessonId));
    if (prerequisites != null) prerequisites.forEach(value -> required.add(value.toString()));
    if (!required.isEmpty()) {
      var rows = completions.findAllByUserIdOrderByLessonIdAscStageAsc(uid);
      var completion = new LessonCompletionSnapshot(s.catalog()::isCurrent);
      rows.forEach(row -> completion.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
      boolean missingCurriculumPrerequisite = false;
      for (String id : required) {
        boolean met = id.startsWith("linked-") ? completion.isComplete(id)
            : rows.stream().anyMatch(row -> id.equals(row.getLessonId()));
        if (met) continue;
        if (prerequisites != null && prerequisites.contains(id)) return null;
        missingCurriculumPrerequisite = true;
      }
      if (missingCurriculumPrerequisite && !topicEntries.canAccess(uid, lessonId)) return null;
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

  /** Recompute a learner snapshot without recording a recommendation or holding a DB connection during inference. */
  public KnowledgeStateResponse knowledgeState(Authentication auth, UUID assignmentId, String requestedLesson) {
    String uid = owner(auth);
    String lessonId = normalizedLesson(requestedLesson);
    var snapshot = transaction.execute(status -> {
      var lesson = eligibleLesson(uid, assignmentId, lessonId);
      var generic = "bubble".equals(lessonId) ? List.<JsonNode>of() : genericRows(uid, lessonId);
      var history = "bubble".equals(lessonId) ? bubbleHistory(uid, false) : genericHistory(generic);
      var modelHistory = "bubble".equals(lessonId) && "minigame".equals(bubbleHistoryScope())
          ? bubbleHistory(uid, true) : history;
      var exercises = lesson == null ? List.<PracticeCatalogService.Exercise>of()
          : "bubble".equals(lessonId) ? catalog.all() : reviewStates(lessonId, lesson.getName(), generic);
      return new KnowledgeContext(history, modelHistory, exercises, features.enabled("practice") && features.enabled("adaptive"), Instant.now());
    });
    AdaptiveGateway.Result result;
    if (!snapshot.enabled()) result = AdaptiveGateway.unavailable("model_not_ready", "adaptive_disabled");
    else if (snapshot.modelHistory().isEmpty()) result = AdaptiveGateway.unavailable("insufficient_history", "no_verified_observations");
    else if (snapshot.exercises().isEmpty()) result = AdaptiveGateway.unavailable("model_not_ready", "no_eligible_exercises");
    else {
      result = infer(lessonId, snapshot.modelHistory(), snapshot.exercises());
      if ("ready".equals(result.getStatus()) && result.getCandidatePredictions() == null)
        result = AdaptiveGateway.unavailable("model_not_ready", "reference_predictions_unavailable");
    }
    var predictions = "ready".equals(result.getStatus()) ? result.getCandidatePredictions()
        : List.<AdaptiveGateway.CandidatePrediction>of();
    var skills = new TreeSet<String>();
    skills.add("bubble".equals(lessonId) ? BubbleTrace.KNOWLEDGE_COMPONENT : lessonId + ".next_action.v1");
    snapshot.history().forEach(row -> skills.add(row.getKcId()));
    predictions.forEach(row -> skills.add(row.kcId()));
    var components = new ArrayList<KnowledgeStateResponse.Component>();
    for (String skill : skills) {
      var observed = snapshot.history().stream().filter(row -> skill.equals(row.getKcId())).toList();
      int correct = observed.stream().mapToInt(AdaptiveGateway.Observation::getResponse).sum();
      var estimated = predictions.stream().filter(row -> skill.equals(row.kcId()))
          .mapToDouble(AdaptiveGateway.CandidatePrediction::predictedCorrectness).summaryStatistics();
      components.add(new KnowledgeStateResponse.Component(skill, observed.size(), correct,
          observed.isEmpty() ? null : (double) correct / observed.size(),
          estimated.getCount() == 0 ? null : estimated.getAverage(),
          estimated.getCount() == 0 ? null : estimated.getMin(),
          estimated.getCount() == 0 ? null : estimated.getMax(), (int) estimated.getCount()));
    }
    return new KnowledgeStateResponse(1, lessonId, snapshot.asOf().toString(), 2000, snapshot.history().size(),
        snapshot.modelHistory().size(), "bubble".equals(lessonId) ? bubbleHistoryScope() : "all_verified",
        result.getStatus(), result.getReasonCode(), result.getModelVersion(), result.getModelArchitecture(), target(lessonId),
        result.getExperimental(), result.getQualityValidated(), result.getHistoryUsed(), result.getHistorySkipped(),
        components, predictions, List.of(
            "Observed correctness uses at most 2000 recent server-graded first responses including supplementary practice; retries do not count.",
            "Model inputs follow historyScope; modelObservationCount and historyUsed/historySkipped may differ from the observed evidence count.",
            "Predicted correctness is estimated on the listed reference exercises, not a measured mastery percentage.",
            "A probability for the next action is not the probability of completing a whole level.",
            "Model validity and experimental status must be considered separately from observed performance."));
  }

  private record KnowledgeContext(List<AdaptiveGateway.Observation> history, List<AdaptiveGateway.Observation> modelHistory,
                                  List<PracticeCatalogService.Exercise> exercises, boolean enabled, Instant asOf) {}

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
    return recommend(owner(auth), request.getClientRequestId(), request.getAssignmentId(),
        normalizedLesson(request.getLessonId()), null, null);
  }

  @Override
  public BubbleNextActionResponse.Replay recommendBubbleReplay(String uid, UUID attemptId, GameDifficulty maximumDifficulty) {
    if (!features.enabled("practice") || !features.enabled("adaptive")) return null;
    UUID requestId = UUID.nameUUIDFromBytes(("bubble-replay:" + attemptId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    var recommendation = recommend(uid, requestId, null, "bubble", attemptId, maximumDifficulty);
    if (!"ready".equals(recommendation.getStatus()) || Boolean.TRUE.equals(recommendation.getTestOnly())
        || !"simplekt".equals(recommendation.getModelArchitecture())
        || !"target-correctness-v1:0.70".equals(recommendation.getPolicyVersion())
        || !"first_swap_opportunity".equals(recommendation.getPredictionTarget())
        || recommendation.getPredictedCorrectness() == null) return null;
    var exercise = catalog.get(recommendation.getExerciseId());
    return new BubbleNextActionResponse.Replay(exercise.getId(), exercise.getVersion(), exercise.getDifficulty(),
        exercise.getInput(), recommendation.getId(), recommendation.getModelVersion(), recommendation.getModelArchitecture(),
        recommendation.getPolicyVersion(), recommendation.getPredictionTarget(), recommendation.getPredictedCorrectness(),
        recommendation.getPracticeFocus());
  }

  private PracticeRecommendationResponse recommend(String uid, UUID requestId, UUID assignmentId, String lessonId,
      UUID sourceAttemptId, GameDifficulty maximumDifficulty) {
    features.requireEnabled("practice");
    features.requireEnabled("adaptive");
    String context = sourceAttemptId != null ? s.encode(s.map("assignmentId", null, "sourceAttemptId", sourceAttemptId.toString()))
        : "bubble".equals(lessonId) ? s.encode(s.map("assignmentId", assignmentId))
        : s.encode(s.map("assignmentId", assignmentId, "lessonId", lessonId));
    String clientRequestId = requestId.toString();

    // Phase 1: load history inside a short read transaction (releases DB connection before HTTP).
    RecommendContext ctx = transaction.execute(status ->
        loadRecommendContext(uid, context, clientRequestId, assignmentId, lessonId, sourceAttemptId, maximumDifficulty));

    // Early return if this clientRequestId was already processed (idempotency).
    if (ctx.cachedResponse() != null) {
      return ctx.cachedResponse();
    }

    // Phase 2: call external AI service — no DB connection held here.
    BubblePracticeFocus appliedFocus = null;
    AdaptiveGateway.Result result;
    if (ctx.history().isEmpty() && !"bubble".equals(lessonId))
      result = AdaptiveGateway.unavailable("insufficient_history", "no_verified_observations");
    else if (ctx.exercises().isEmpty())
      result = AdaptiveGateway.unavailable("model_not_ready", "no_eligible_exercises");
    else if (ctx.history().isEmpty())
      result = AdaptiveGateway.unavailable("insufficient_history", "no_observations");
    else if (ctx.focusExercises().isEmpty()) result = infer(lessonId, ctx.history(), ctx.exercises());
    else {
      result = infer(lessonId, ctx.history(), ctx.focusExercises(), true);
      if ("ready".equals(result.getStatus())) appliedFocus = ctx.focus();
      else if (Set.of("no_supported_focus_exercises", "candidate_filter_not_supported")
          .contains(Objects.toString(result.getReasonCode(), "")))
        result = infer(lessonId, ctx.history(), ctx.exercises());
    }

    String id = s.id();
    boolean ready = "ready".equals(result.getStatus());
    var response = new PracticeRecommendationResponse(id, result.getStatus(), ready ? result.getExerciseId() : null,
        ready ? result.getPredictedCorrectness() : null, result.getModelVersion(), result.getPolicyVersion(),
        result.getReasonCode(), target(lessonId), ctx.history().size(), result.getHistoryUsed(),
        result.getHistorySkipped(), lessonId, encoding(lessonId),
        "bubble".equals(lessonId) ? "playable_exercise" : "review_state", result.getTestOnly(),
        result.getModelArchitecture(), result.getExperimental(), result.getQualityValidated(), result.getDeploymentPurpose(),
        appliedFocus == null ? null : appliedFocus.key());

    // A classroom review can be requested again after the learner gains suitable history or AI recovers.
    if (sourceAttemptId != null && !ready) return response;

    // Phase 3: persist result inside a separate write transaction.
    return transaction.execute(status -> saveRecommendation(uid, clientRequestId, context, id, response, lessonId));
  }

  private AdaptiveGateway.Result infer(String lessonId, List<AdaptiveGateway.Observation> history,
      List<PracticeCatalogService.Exercise> exercises) {
    return infer(lessonId, history, exercises, false);
  }

  private AdaptiveGateway.Result infer(String lessonId, List<AdaptiveGateway.Observation> history,
      List<PracticeCatalogService.Exercise> exercises, boolean allowUnmappedCandidates) {
    var input = new AdaptiveGateway.Request(1, target(lessonId), encoding(lessonId), history,
        exercises.stream().map(this::candidate).toList(), lessonId);
    if ("bubble".equals(lessonId)) input.setHistoryScope(bubbleHistoryScope());
    if (allowUnmappedCandidates) input.setAllowUnmappedCandidates(true);
    return gateway.recommend(input);
  }

  private record RecommendContext(PracticeRecommendationResponse cachedResponse,
      List<PracticeCatalogService.Exercise> exercises, List<AdaptiveGateway.Observation> history,
      BubblePracticeFocus focus, List<PracticeCatalogService.Exercise> focusExercises) {}

  /**
   * Acquires the per-user serialization lock, checks idempotency, and loads history.
   * Returns immediately with a non-null {@code cachedResponse} when the request was already
   * processed; otherwise returns the exercises and history needed for the AI call.
   */
  private RecommendContext loadRecommendContext(String uid, String context, String clientRequestId, UUID assignmentId, String lessonId,
      UUID sourceAttemptId, GameDifficulty maximumDifficulty) {
    // Serialize concurrent requests for the same user (FOR UPDATE on learner profile row).
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);

    var old = recommendations.findByUserIdAndClientRequestId(uid, clientRequestId);
    if (old.isPresent()) {
      if (!old.get().getContextJson().equals(context))
        throw ApplicationException.resourceConflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
      return new RecommendContext(s.decode(old.get().getResponseJson(), PracticeRecommendationResponse.class),
          List.of(), List.of(), null, List.of());
    }

    var lesson = eligibleLesson(uid, assignmentId, lessonId);
    var generic = "bubble".equals(lessonId) || lesson == null ? List.<JsonNode>of() : genericRows(uid, lessonId);
    var exercises = lesson == null ? List.<PracticeCatalogService.Exercise>of()
        : "bubble".equals(lessonId) ? catalog.all() : reviewStates(lessonId, lesson.getName(), generic);
    if (sourceAttemptId != null) {
      exercises = exercises.stream()
          .filter(exercise -> GameDifficulty.fromValue(exercise.getDifficulty()).compareTo(maximumDifficulty) <= 0)
          .toList();
    } else if (exercises.size() > 1) {
      String lastExercise = recommendations.findRecentPractice(uid).stream()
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
      return new RecommendContext(null, exercises, genericHistory(generic), null, List.of());
    }
    boolean minigameOnly = "minigame".equals(bubbleHistoryScope());
    var history = bubbleHistory(uid, minigameOnly, sourceAttemptId != null && minigameOnly && !bubbleFeatureModelEnabled);
    var focus = history.focus();
    var focusExercises = focus == null ? List.<PracticeCatalogService.Exercise>of() :
        java.util.stream.Stream.concat(exercises.stream(), catalog.bubbleReviewExercises().stream())
            .filter(exercise -> GameDifficulty.fromValue(exercise.getDifficulty()).compareTo(maximumDifficulty) <= 0)
            .filter(exercise -> BubblePracticeFocus.forBoard(new BubbleTrace(exercise.getInput()).snapshot()) == focus)
            .toList();
    return new RecommendContext(null, exercises, history.observations(), focus, focusExercises);
  }

  private List<AdaptiveGateway.Observation> genericHistory(List<JsonNode> rows) {
    return rows.stream().map(row -> new AdaptiveGateway.Observation(row.path("questionId").asText(),
        row.path("kcId").asText(), row.path("correct").asBoolean() ? 1 : 0)).toList();
  }

  private List<AdaptiveGateway.Observation> bubbleHistory(String uid, boolean minigameOnly) {
    return bubbleHistory(uid, minigameOnly, false).observations();
  }

  private record BubbleHistory(List<AdaptiveGateway.Observation> observations, BubblePracticeFocus focus) {}

  private BubbleHistory bubbleHistory(String uid, boolean minigameOnly, boolean findFocus) {
    // Arrival order is deterministic across offline attempts; sequence orders decisions within each upload.
    var activities = minigameOnly ? List.of("minigame") : List.of("minigame", "supplementary");
    var rows = new ArrayList<>(interactions.findRecentBubbleEvaluations(uid, activities, PageRequest.of(0, 2000)));
    Collections.reverse(rows);
    var history = new ArrayList<AdaptiveGateway.Observation>();
    var evidence = new ArrayList<BubblePracticeFocus.Response>();
    for (var row : rows) {
      var e = (Map<?, ?>) s.decode(row);
      if ("bubble-board-descending-v1".equals(e.get("encodingVersion"))) continue;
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
      boolean correct = Boolean.TRUE.equals(e.get("correct"));
      history.add(new AdaptiveGateway.Observation(
          PracticeCatalogService.questionId(snapshot),
          BubbleTrace.KNOWLEDGE_COMPONENT,
          correct ? 1 : 0, board(snapshot)));
      if (findFocus && Boolean.TRUE.equals(e.get("serverVerified"))) {
        var side = BubblePracticeFocus.forBoard(snapshot);
        if (side != null) evidence.add(new BubblePracticeFocus.Response(side, correct));
      }
    }

    return new BubbleHistory(history, BubblePracticeFocus.fromRecent(evidence));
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

  private AdaptiveGateway.Candidate candidate(PracticeCatalogService.Exercise exercise) {
    var candidate = new AdaptiveGateway.Candidate(exercise.getId(), exercise.getQuestionId(), exercise.getKcId());
    if ("bubble".equals(exercise.getLessonId())) candidate.setBefore(board(new BubbleTrace(exercise.getInput()).snapshot()));
    return candidate;
  }

  private static Map<String, Object> board(BubbleTrace.Snapshot snapshot) {
    return Map.of("items", snapshot.getItems().stream().map(item -> Map.of("value", item.getValue())).toList(),
        "pair", snapshot.getPair(), "end", snapshot.getEnd(), "pass", snapshot.getPass());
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
