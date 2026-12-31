package edu.algoventure.service.impl;

import edu.algoventure.service.GameDatabaseClock;
import edu.algoventure.domain.game.SortOrder;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.CollectionMixedTrace;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.service.GuestBubbleTransferService;
import edu.algoventure.service.AchievementService;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Algorithm;
import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LearningInteractionId;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.GameProgressService;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.LearnerProfileService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.SearchChallengeService;
import edu.algoventure.service.CollectionChallengeService;
import edu.algoventure.service.GraphChallengeService;
import edu.algoventure.service.SortChallengeService;
import edu.algoventure.service.GameStageScores;
import edu.algoventure.service.LinkedRouteChallengeService;
import edu.algoventure.service.TreeTraversalChallengeService;
import edu.algoventure.service.TreeWorkChallengeService;
import edu.algoventure.service.MatrixChallengeService;
import edu.algoventure.service.MapCourseService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LessonCompletionServiceImpl implements LessonCompletionService {
  private final PortalService portal;
  private final GameProgressService progress;
  private final AccountRepository accounts;
  private final AccountService users;
  private final LearnerProfileService learnerProfiles;
  private final EntityManager entityManager;
  private final AlgorithmRepository algorithms;
  private final CompletionRecordRepository completions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final GameChallengeRepository challenges;
  private final LearningAttemptRepository learningAttempts;
  private final LearningInteractionRepository learningInteractions;
  private final SearchChallengeService searchChallenges;
  private final CollectionChallengeService collectionChallenges;
  private final GameDatabaseClock gameClock;
  private final edu.algoventure.service.ClassroomGames classroomGames;
  private final edu.algoventure.service.ClassroomLifecycle classroomLifecycle;
  private final GraphChallengeService graphChallenges;
  private final SortChallengeService sortChallenges;
  private final GameStageScores stageScores;
  private final LinkedRouteChallengeService linkedRoutes;
  private final TreeTraversalChallengeService treeTraversals;
  private final TreeWorkChallengeService treeWork;
  private final MatrixChallengeService matrixChallenges;
  private final MapCourseService mapCourses;
  private final TopicEntryService topicEntries;
  private final GuestBubbleTransferService guestBubble;
  private final AchievementService achievements;

  @Override
  public Submission completeForPlayer(String email, CompleteLessonRequest request) {
    Instant receivedAt = classroomGames.writeTime();
    // The game previously looked up the same user and then issued two write locks.
    // First access still uses the normal initialization path, which also holds this lock.
    String userId = accounts.lockInitializedGameWriter(email.toLowerCase(Locale.ROOT)).orElseGet(() -> {
      var user = users.byEmail(email);
      learnerProfiles.ensureProfile(user.id(), user.name());
      return user.id();
    });
    return new Submission(userId, completeLocked(userId, request, receivedAt, false));
  }

  @Override
  public Result complete(String userId, CompleteLessonRequest request) {
    Instant submittedAt = gameClock.now();
    accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
    return completeLocked(userId, request, submittedAt, false);
  }

  @Override
  public void completeFromUpload(String userId, CompleteLessonRequest request, Instant receivedAt) {
    var result = completeLocked(userId, request, receivedAt, true);
    if (result.checkAchievements()) achievements.completedAssignment(userId, request.getClientAttemptId().toString());
  }

  // Both entry points hold the account lock through receipt checks, evidence reads and award writes.
  private Result completeLocked(String userId, CompleteLessonRequest request, Instant submittedAt,
                                boolean checkedOnUpload) {
    String lessonId = request.getLessonId();
    String assignmentId = request.getAssignmentId();
    String attemptId = request.getClientAttemptId().toString();
    int stage = request.getStage();
    if (!portal.catalog().isCurrent(lessonId)) throw new ResourceNotFoundException();

    var previous = acceptedAttempts.findById(new AcceptedAttemptId(userId, attemptId));
    if (previous.isPresent()) {
      var receipt = previous.get();
      validateRetry(receipt, lessonId, stage, assignmentId);
      return new Result(acceptedAttempts.confirmedScore(receipt), false);
    }
    if (LessonConfiguration.hasCourseStageTimeLimits(lessonId)) {
      var issued = challenges.findById(attemptId)
          .filter(row -> userId.equals(row.getUserId()) && lessonId.equals(row.getLessonId())).orElse(null);
      var mapStage = issued == null ? null : MapCourseService.stageOf(portal.decode(issued.getInputJson(), JsonNode.class));
      if (mapStage != null) return completeMapCourseStage(userId, request, mapStage);
    }

    var assignment = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId, true, submittedAt);
    // Check before running a newer validator against an older incompatible trace.
    var original = assignment == null ? java.util.Optional.<edu.algoventure.model.GameChallenge>empty()
        : challenges.findIssued(attemptId,userId,lessonId,assignmentId);
    original.ifPresent(issued -> classroomGames.checkIssued(issued,submittedAt));
    boolean custom = assignment != null && usesCustomGameplay(lessonId, assignment.getLessonConfigs());
    boolean unlocksMap = !searchChallenges.supports(lessonId)
        || searchChallenges.verify(userId, request) == GameDifficulty.HARD;
    var attempt = learningAttempts.findById(new LearningAttemptId(userId, attemptId))
        .filter(row -> lessonId.equals(row.getLessonId())).orElse(null);
    if (attempt != null && attempt.getStatus() == AttemptStatus.TIMED_OUT)
      throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian.");
    LessonAttemptScore score = stageScores.terminal(userId, attemptId).orElse(null);
    if (score == null && attempt != null && attempt.getFinalizedLegacyScore() != null) {
      var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
      if ("bubble".equals(lessonId) || metadata.path("stage").asInt() == stage) {
        score = portal.decode(attempt.getFinalizedLegacyScore(), LessonAttemptScore.class);
      }
    }
    unlocksMap &= !CollectionTrace.supports(lessonId)
        || collectionChallenges.verify(userId, request) == GameDifficulty.HARD
        || !CollectionMixedTrace.supports(lessonId);
    if (GraphTrace.supports(lessonId)) unlocksMap = graphChallenges.verify(userId, request) == GameDifficulty.HARD;
    if (SortTrace.supports(lessonId)) unlocksMap = sortChallenges.verify(userId, request) == GameDifficulty.HARD;
    if (linkedRoutes.supports(lessonId)) linkedRoutes.verify(userId, request);
    if (treeTraversals.supports(lessonId)) treeTraversals.verify(userId, request);
    if (TreeWorkTrace.supports(lessonId)) treeWork.verify(userId, request);
    boolean matrix = MatrixTrace.supports(lessonId);
    if (matrix) matrixChallenges.verify(userId, request);
    if ("bubble".equals(lessonId)) {
      var difficulty = verifyBubbleCompletion(userId, attemptId, assignmentId, custom);
      unlocksMap = difficulty != GameDifficulty.MEDIUM;
    }
    // A stage score alone does not reserve the submission time. Older clients send the
    // required action proof later. The combined upload has checked this same bound already.
    if (!checkedOnUpload && score != null && original.isPresent()) {
      var board = original.get();
      if (board.getTimeLimitSeconds() != null
          && !board.acceptsSubmissionAt(classroomGames.effectiveTime(board, submittedAt)))
        throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian. Hãy bắt đầu lượt mới.");
    }
    if (score == null) {
      verifyWithoutFinalizedScore(userId, request, attempt == null ? null : attempt.getStatus(), submittedAt);
      if (attempt != null && attempt.getClientTimeScore() != null)
        throw ApplicationException.validationFailed("Máy chủ chưa xác minh điểm thời gian của lượt chơi.");
    }
    if (matrix) verifyMatrixCompletion(userId, attemptId, lessonId, stage, assignmentId);
    if (score != null && score.stars() == 0)
        throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian sau khi tính lỗi.");
    int assignedStage=stage;
    if (assignment != null) {
      assignedStage=original.map(edu.algoventure.model.GameChallenge::getClassroomStage).orElse(stage);
      classroomGames.validate(assignment,userId,lessonId,assignedStage,submittedAt);
    }
    Instant completedAt = assignment == null
        ? completeMapLesson(userId, lessonId, stage, unlocksMap)
        : completeAssignedAttempt(userId, assignment, lessonId, assignedStage, submittedAt);
    var receipt = AcceptedAttempt.accepted(userId, attemptId, lessonId, stage, assignmentId,
        assignment == null ? portal.id() : null, completedAt, score);
    insertReceipt(receipt);
    if(assignment!=null) {
      classroomLifecycle.notifyGame(assignment.getClassId(),assignmentId,userId,lessonId,assignedStage,score==null||score.score()==null?null:score.score()/10.0);
      classroomGames.consumeIfComplete(assignment,userId);
    } else classroomLifecycle.completedMap(userId,lessonId,stage,score);
    return new Result(score, true);
  }

  private void insertReceipt(AcceptedAttempt receipt) {
    // Replays returned above. Avoid a second lookup by merge, but flush before
    // subsequent JDBC reads of the accepted attempt and the progress rows.
    entityManager.persist(receipt);
    // Flush through Spring Data so a constraint failure still maps to HTTP 409.
    acceptedAttempts.flush();
  }

  private Result completeMapCourseStage(String userId, CompleteLessonRequest request,
      MapCourseService.Stage stage) {
    String attemptId = request.getClientAttemptId().toString();
    String lessonId = request.getLessonId();
    if (request.getAssignmentId() != null || stage.number() != request.getStage())
      throw ApplicationException.validationFailed("Kết quả không khớp chặng bản đồ đã cấp.");
    var attempt = learningAttempts.findById(new LearningAttemptId(userId, attemptId))
        .filter(row -> lessonId.equals(row.getLessonId())).orElse(null);
    if (attempt == null || attempt.getStatus() == AttemptStatus.IN_PROGRESS)
      throw ApplicationException.serviceUnavailable("Nhật ký chặng đang chờ đồng bộ. Vui lòng thử lại.");
    if (attempt.getStatus() != AttemptStatus.COMPLETED)
      throw ApplicationException.validationFailed("Lượt chơi chưa hoàn thành chặng.");
    var terminal = new LearningInteractionId(userId, attemptId, attempt.getEventCount());
    var evaluation = learningInteractions.findById(terminal).filter(row -> "completed".equals(row.getKind()))
        .map(row -> portal.decode(row.getEvaluation(), JsonNode.class)).orElse(null);
    var score = stageScores.terminal(userId, attemptId).orElse(null);
    if (evaluation == null || !evaluation.path("completionVerified").asBoolean()
        || evaluation.path("clearedStage").asInt() != stage.number() || score == null || score.stars() == 0)
      throw ApplicationException.validationFailed("Máy chủ chưa xác minh thao tác và thời gian của chặng.");

    requirePrerequisites(userId, publishedLesson(lessonId), loadCompletion(userId));
    boolean finished = mapCourses.accept(userId, lessonId, stage, score) && stage.number() == 3;
    Instant completedAt = finished ? completeMapLesson(userId, lessonId, 1, true) : null;
    insertReceipt(AcceptedAttempt.accepted(userId, attemptId, lessonId, stage.number(),
        null, finished ? portal.id() : null, completedAt, score));
    classroomLifecycle.completedMap(userId,lessonId,stage.number(),score);
    return new Result(score, finished);
  }

  private void verifyWithoutFinalizedScore(String userId, CompleteLessonRequest request, AttemptStatus status,
      Instant submittedAt) {
    String lesson = request.getLessonId();
    boolean courseOnMap = request.getAssignmentId() == null && LessonConfiguration.hasCourseStageTimeLimits(lesson);
    var challenge = challenges.findIssued(request.getClientAttemptId().toString(), userId, lesson, request.getAssignmentId())
        .orElse(null);
    if (challenge == null) return;
    if ("dijkstra".equals(lesson)
        && portal.decode(challenge.getInputJson(), JsonNode.class).hasNonNull("dijkstraTraceBack")) {
      if (status == null || status == AttemptStatus.IN_PROGRESS)
        throw ApplicationException.serviceUnavailable("Nhật ký Dijkstra đang chờ đồng bộ. Vui lòng thử lại.");
      throw ApplicationException.validationFailed("Máy chủ chưa xác minh các thao tác Dijkstra của lượt chơi.");
    }
    boolean treeTraversal = TreeTraversalTrace.supports(lesson);
    JsonNode issuedInput = courseOnMap || treeTraversal ? portal.decode(challenge.getInputJson(), JsonNode.class) : null;
    if ((courseOnMap && issuedInput.path("stageTimeLimits").isArray())
        || (treeTraversal && TreeTraversalTrace.usesManualActions(issuedInput))) {
      if (status == null || status == AttemptStatus.IN_PROGRESS)
        throw ApplicationException.serviceUnavailable("Nhật ký các chặng đang chờ đồng bộ. Vui lòng thử lại.");
      throw ApplicationException.validationFailed(issuedInput.hasNonNull("classroomStage")
          ? "Máy chủ chưa xác minh hoàn thành chặng được giao trong thời gian đã cấp."
          : "Máy chủ chưa xác minh hoàn thành đủ ba chặng trong thời gian đã cấp.");
    }
    boolean sort = SortTrace.supports(lesson);
    boolean collection = CollectionTrace.supports(lesson);
    Integer limit = challenge.getTimeLimitSeconds();
    if (limit == null && !sort && !collection && challenge.getResultConfig() != null)
      limit = LessonConfiguration.from(portal.decode(challenge.getResultConfig(), JsonNode.class))
          .timeLimitFor(challenge.getDifficulty());
    if (limit == null && !sort && !collection) return;
    if (!challenge.acceptsSubmissionAt(classroomGames.effectiveTime(challenge,submittedAt), limit)) {
      if (sort)
        throw ApplicationException.validationFailed("Lượt sắp xếp đã hết hạn hoặc thiếu thời hạn đã cấp. Hãy bắt đầu lượt mới.");
      if (collection)
        throw ApplicationException.validationFailed("Lượt Stack/Queue đã hết hạn hoặc thiếu thời hạn đã cấp. Hãy bắt đầu lượt mới.");
      throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian.");
    }
  }

  private void verifyMatrixCompletion(String userId, String attemptId, String lessonId, int stage, String assignmentId) {
    var attempt = learningAttempts.findById(new LearningAttemptId(userId, attemptId))
        .filter(row -> lessonId.equals(row.getLessonId()) && row.getStatus() == AttemptStatus.COMPLETED)
        .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký Matrix hoàn chỉnh cho lượt này."));
    var metadata = portal.decode(attempt.getMetadata(), JsonNode.class);
    String source = assignmentId == null ? PracticeSource.MAP.value() : PracticeSource.CLASSROOM.value();
    if (metadata.path("stage").asInt() != stage || !source.equals(metadata.path("source").asText())
        || !Objects.equals(assignmentId, metadata.path("assignmentId").asText(null))
        || !"gameplay-v1".equals(metadata.path("engineVersion").asText()) || !"play".equals(metadata.path("mode").asText())
        || !attemptId.equals(metadata.path("serverChallengeId").asText()) || metadata.hasNonNull("activity")) {
      throw ApplicationException.validationFailed("Nhật ký Matrix không khớp lượt hoàn thành.");
    }
    var terminalId = new LearningInteractionId(userId, attemptId, attempt.getEventCount());
    boolean verified = learningInteractions.findById(terminalId)
        .filter(row -> "completed".equals(row.getKind()))
        .map(row -> portal.decode(row.getEvaluation(), JsonNode.class).path("matrixCompletionVerified").asBoolean(false))
        .orElse(false);
    if (!verified) throw ApplicationException.validationFailed("Máy chủ chưa xác minh đủ các chặng Matrix.");
  }

  private void validateRetry(AcceptedAttempt accepted, String lessonId, int stage, String assignmentId) {
    // Practice-only legacy rows have unknown assignment provenance.
    if (!accepted.getLessonId().equals(lessonId) || accepted.getStage() != stage
        || accepted.isReceiptRecorded() && !Objects.equals(accepted.getAssignmentId(), assignmentId)) {
      throw ApplicationException.validationFailed("Mã lượt chơi đã được dùng với cấu hình khác.");
    }
  }

  private Instant completeMapLesson(String userId, String lessonId, int stage, boolean unlocksMap) {
    if (CatalogService.currentLessons(lessonId).size() > 1) {
      throw ApplicationException.validationFailed("Hãy hoàn thành đủ ba thao tác của bài học này.");
    }
    var lesson = publishedLesson(lessonId);
    boolean linked = lessonId.startsWith("linked-");
    if (!linked && stage != 1) throw ApplicationException.validationFailed("Chặng học không hợp lệ.");

    var completion = loadCompletion(userId);
    requirePrerequisites(userId, lesson, completion);
    if (linked && !completion.hasPreviousLinkedStages(lessonId, stage)) {
      throw ApplicationException.validationFailed("Hãy hoàn thành chặng trước của bài học.");
    }

    var now = Instant.now();
    var completedAt = linked ? now.truncatedTo(ChronoUnit.MICROS) : now;
    if (unlocksMap && !completion.isComplete(lessonId) && !completion.hasLinkedStage(lessonId, stage)) {
      entityManager.persist(new CompletionRecord(portal.id(), userId, lessonId, stage, completedAt));
      completion.add(lessonId, stage, completedAt);
    }
    progress.recordAcceptedAttempt(userId, lessonId, stage, completion, completedAt);
    return completedAt;
  }

  private Instant completeAssignedAttempt(String userId, AssignmentResponse assignment, String lessonId,
      int stage, Instant receivedAt) {
    var completedAt = receivedAt.truncatedTo(ChronoUnit.MICROS);
    if(classroomGames.completed(assignment,userId,lessonId,stage))
      completeAssignment(assignment.getId(),userId,lessonId,completedAt);
    return completedAt;
  }

  private Algorithm publishedLesson(String lessonId) {
    return algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
        .orElseThrow(ResourceNotFoundException::new);
  }

  private LessonCompletionSnapshot loadCompletion(String userId) {
    var snapshot = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    completions.findAllByUserIdOrderByLessonIdAscStageAsc(userId)
        .forEach(row -> snapshot.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
    if (!snapshot.isComplete("bubble") && guestBubble.find(userId).map(GuestBubbleTransferService.Transfer::passedEasy).orElse(false))
      snapshot.add("bubble", 1, null);
    return snapshot;
  }

  private void requirePrerequisites(String userId, Algorithm lesson, LessonCompletionSnapshot completion) {
    if (!configuredPrerequisites(lesson).stream().allMatch(completion::isComplete)
        || (!LessonPrerequisites.requiredBefore(lesson.getId()).stream().allMatch(completion::isComplete)
            && !topicEntries.canAccess(userId, lesson.getId()))) {
      throw ApplicationException.validationFailed("Hãy hoàn thành bài tiên quyết trước.");
    }
  }

  private LessonCompletionSnapshot loadAssignmentCompletion(String assignmentId, String userId) {
    var snapshot = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    acceptedAttempts.findAssignmentReceipts(userId, List.of(assignmentId))
        .forEach(row -> snapshot.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
    return snapshot;
  }

  private void completeAssignedLessons(AssignmentResponse assignment, String userId, String lessonId,
      LessonCompletionSnapshot completion) {
    for (String assignedLesson : assignment.getLessonIds()) {
      var required = CatalogService.currentLessons(assignedLesson);
      if (required.contains(lessonId) && required.stream().allMatch(completion::isComplete)
          && required.stream().noneMatch(id -> usesCustomGameplay(id, assignment.getLessonConfigs()))) {
        completeAssignment(assignment.getId(), userId, assignedLesson, Instant.now());
      }
    }
  }

  private boolean usesCustomGameplay(String lessonId, Map<String, ?> configs) {
    return configs.containsKey(lessonId) && AssignmentService.supportsCustomGameplay(lessonId);
  }

  private List<String> configuredPrerequisites(Algorithm algorithm) {
    var prerequisites = portal.decode(algorithm.getConfig(), JsonNode.class).path("prerequisites");
    if (prerequisites.isMissingNode() || prerequisites.isNull()) {
      return List.of();
    }
    if (!prerequisites.isArray()) {
      throw new IllegalStateException("Prerequisites must be an array for lesson " + algorithm.getId());
    }
    var ids = new ArrayList<String>(prerequisites.size());
    for (var prerequisite : prerequisites) {
      if (!prerequisite.isTextual()) {
        throw new IllegalStateException("Invalid prerequisite for lesson " + algorithm.getId());
      }
      ids.add(prerequisite.textValue());
    }
    return ids;
  }

  private boolean completeAssignment(String assignmentId, String userId, String lessonId, Instant completedAt) {
    var existing = completions.findByAssignmentIdAndUserIdAndLessonId(assignmentId, userId, lessonId);
    if (existing.isPresent() && existing.get().isAwardRecorded()) return false;
    if (existing.isPresent()) existing.get().recordAssignmentAward(completedAt);
    else entityManager.persist(CompletionRecord.assignment(portal.id(), assignmentId, userId, lessonId, completedAt));
    return true;
  }

  private GameDifficulty verifyBubbleCompletion(String userId, String attemptId, String assignmentId, boolean custom) {
    var attempt = learningAttempts.findById(new LearningAttemptId(userId, attemptId))
        .filter(log -> log.getStatus() == AttemptStatus.COMPLETED && "bubble".equals(log.getLessonId()))
        .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
    var challenge = challenges.findIssued(attemptId, userId, "bubble", assignmentId)
        .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
    var metadata = (Map<?, ?>) portal.decode(attempt.getMetadata());
    var source = assignmentId == null ? PracticeSource.MAP : PracticeSource.CLASSROOM;
    if (!"bubble-v1".equals(metadata.get("engineVersion")) || !"play".equals(metadata.get("mode"))
        || !source.value().equals(metadata.get("source")) || !Objects.equals(assignmentId, metadata.get("assignmentId"))
        || metadata.get("activity") != null || !challenge.getDifficulty().equals(metadata.get("difficulty"))
        || !(metadata.get("input") instanceof List<?> input) || !input.equals(SortOrder.values(portal.decode(challenge.getInputJson(), JsonNode.class)))
        || !SortOrder.issued(portal.decode(challenge.getInputJson(), JsonNode.class)).equals(Objects.toString(metadata.get("sortOrder"), "ascending"))) {
      throw ApplicationException.validationFailed("Nhật ký Bubble Sort không khớp đề máy chủ đã cấp.");
    }
    var difficulty = GameDifficulty.fromValue(challenge.getDifficulty());
    if (custom) return difficulty;

    if ((assignmentId != null && difficulty != GameDifficulty.HARD) || input.size() != GameServiceImpl.bubbleSize(difficulty)
        || new HashSet<>(input).size() != input.size()
        || input.stream().anyMatch(value -> !(value instanceof Integer n) || n < 1 || n > 19)) {
      throw ApplicationException.validationFailed("Đề Bubble Sort không hợp lệ cho độ khó này.");
    }
    if (!learningInteractions.existsByUserIdAndClientAttemptIdAndKind(userId, attemptId, "move")) {
      throw ApplicationException.validationFailed("Lượt Bubble Sort phải có thao tác đổi chỗ.");
    }
    return difficulty;
  }
}
