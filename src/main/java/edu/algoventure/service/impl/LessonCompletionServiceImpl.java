package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Algorithm;
import edu.algoventure.model.AssignmentCompletion;
import edu.algoventure.model.AssignmentProgress;
import edu.algoventure.model.AssignmentProgressId;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LessonCompletion;
import edu.algoventure.model.PracticeEvent;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentCompletionRepository;
import edu.algoventure.repository.AssignmentProgressRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.BubbleChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.repository.LessonCompletionRepository;
import edu.algoventure.repository.PracticeEventRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.GameProgressService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.PortalService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LessonCompletionServiceImpl implements LessonCompletionService {
  private static final ZoneId ASSIGNMENT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

  private final PortalService portal;
  private final GameProgressService progress;
  private final AlgorithmRepository algorithms;
  private final AssignmentRepository assignments;
  private final AssignmentCompletionRepository assignmentCompletions;
  private final AssignmentProgressRepository assignmentProgress;
  private final LessonCompletionRepository lessonCompletions;
  private final PracticeEventRepository practiceEvents;
  private final BubbleChallengeRepository challenges;
  private final LearningAttemptRepository learningAttempts;
  private final LearningInteractionRepository learningInteractions;

  @Override
  public void complete(String userId, CompleteLessonRequest request) {
    String lessonId = request.getLessonId();
    String assignmentId = request.getAssignmentId();
    UUID attemptId = request.getClientAttemptId();
    int stage = request.getStage();
    if (!portal.catalog().isCurrent(lessonId)) throw new ResourceNotFoundException();

    if (assignmentId != null) {
      var assignment = portal.learnerAssignment(userId, assignmentId, lessonId);
      if (assignment.getLessonConfigs().containsKey(lessonId)) {
        completeCustomAssignment(userId, assignmentId, lessonId, attemptId, stage);
        return;
      }
    }

    var previous = practiceEvents.findByUserIdAndClientId(userId, attemptId.toString());
    if (previous.isPresent()) {
      var attempt = previous.get();
      if (!attempt.getLessonId().equals(lessonId) || attempt.getStage() != stage) {
        throw ApplicationException.validationFailed("Mã lượt chơi đã được dùng cho bài khác.");
      }
      return;
    }

    if (CatalogService.currentLessons(lessonId).size() > 1) {
      throw ApplicationException.validationFailed("Hãy hoàn thành đủ ba thao tác của bài học này.");
    }
    var lesson = publishedLesson(lessonId);
    boolean linked = lessonId.startsWith("linked-");
    if (!linked && stage != 1) throw ApplicationException.validationFailed("Chặng học không hợp lệ.");
    if ("bubble".equals(lessonId)) verifyBubbleCompletion(userId, attemptId);

    var completion = loadCompletion(userId);
    requirePrerequisites(lesson, completion);
    if (linked && stage > 1 && !completion.hasLinkedStage(lessonId, stage - 1)) {
      throw ApplicationException.validationFailed("Hãy hoàn thành chặng trước của bài học.");
    }

    var completedAt = Instant.now();
    practiceEvents.save(new PracticeEvent(portal.id(), userId, attemptId.toString(), lessonId, stage, completedAt));
    if (!completion.isComplete(lessonId) && !completion.hasLinkedStage(lessonId, stage)) {
      lessonCompletions.save(new LessonCompletion(portal.id(), userId, lessonId, stage, completedAt));
      completion.add(lessonId, stage);
    }
    boolean finished = completion.isComplete(lessonId);
    progress.recordAcceptedAttempt(userId, lessonId, stage, finished, completedAt);
    if (finished) updateAssignments(userId, lessonId, completion);
  }

  private void completeCustomAssignment(String userId, String assignmentId, String lessonId, UUID attemptId, int stage) {
    requirePrerequisites(publishedLesson(lessonId), loadCompletion(userId));
    if (stage != 1) throw ApplicationException.validationFailed("Chặng của bài giao không hợp lệ.");
    if ("bubble".equals(lessonId)) verifyAssignedBubble(userId, attemptId, assignmentId);
    if (completeAssignment(assignmentId, userId, lessonId)) {
      progress.recordAcceptedAssignmentAttempt(userId);
    }
  }

  private Algorithm publishedLesson(String lessonId) {
    return algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
        .orElseThrow(ResourceNotFoundException::new);
  }

  private LessonCompletionSnapshot loadCompletion(String userId) {
    var snapshot = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(userId)
        .forEach(row -> snapshot.add(row.getLessonId(), row.getStage()));
    return snapshot;
  }

  private void requirePrerequisites(Algorithm lesson, LessonCompletionSnapshot completion) {
    var required = new LinkedHashSet<>(LessonPrerequisites.requiredBefore(lesson.getId()));
    required.addAll(configuredPrerequisites(lesson));
    if (!required.stream().allMatch(completion::isComplete)) {
      throw ApplicationException.validationFailed("Hãy hoàn thành bài tiên quyết trước.");
    }
  }

  private void updateAssignments(String userId, String lessonId, LessonCompletionSnapshot completion) {
    var today = LocalDate.now(ASSIGNMENT_ZONE);
    for (var assignment : assignments.findActiveForLearner(userId, AssignmentStatus.ACTIVE)) {
      if (assignment.getDue() != null && today.isAfter(assignment.getDue())) continue;
      var ids = portal.decode(assignment.getLessonIds(), new TypeReference<List<String>>() {});
      var custom = portal.decode(assignment.getLessonConfigs(), new TypeReference<Map<String, JsonNode>>() {});
      for (String assignedLesson : ids) {
        var required = CatalogService.currentLessons(assignedLesson);
        if (custom.containsKey(assignedLesson) || required.stream().anyMatch(custom::containsKey)) continue;
        boolean finished = assignedLesson.equals(lessonId)
            || required.contains(lessonId) && required.stream().allMatch(completion::isComplete);
        if (finished) completeAssignment(assignment.getId(), userId, assignedLesson);
      }
    }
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

  private boolean completeAssignment(String assignmentId, String userId, String lessonId) {
    var key = new AssignmentProgressId(assignmentId, userId, lessonId);
    if (assignmentCompletions.existsById(key)) return false;
    var completedAt = OffsetDateTime.now(ZoneOffset.UTC);
    assignmentCompletions.save(new AssignmentCompletion(assignmentId, userId, lessonId, completedAt));
    assignmentProgress.save(new AssignmentProgress(key, completedAt));
    return true;
  }

  private Optional<LearningAttempt> completedAttempt(String uid, UUID attempt) {
    return learningAttempts.findById(new LearningAttemptId(uid, attempt.toString()))
        .filter(log -> log.getStatus() == AttemptStatus.COMPLETED);
  }

  private void verifyAssignedBubble(String uid, UUID attempt, String assignment) {
    if (completedAttempt(uid, attempt).isEmpty() || challenges.findById(attempt.toString())
        .filter(challenge -> uid.equals(challenge.getUserId()) && assignment.equals(challenge.getAssignmentId()))
        .isEmpty())
      throw ApplicationException.validationFailed("Chưa có nhật ký hoàn thành hợp lệ cho bài giao này.");
  }

  private void verifyBubbleCompletion(String uid, UUID attemptId) {
    var attempt = completedAttempt(uid, attemptId).filter(log -> "bubble".equals(log.getLessonId()))
        .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
    var challenge = challenges.findById(attemptId.toString()).filter(row -> uid.equals(row.getUserId()))
        .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
    if (challenge.getAssignmentId() != null) {
      var assignment = assignments.findById(challenge.getAssignmentId()).orElseThrow(ResourceNotFoundException::new);
      var configs = (Map<?, ?>) portal.decode(assignment.getLessonConfigs());
      if (configs.containsKey("bubble"))
        throw ApplicationException.validationFailed("Lượt chơi tùy chỉnh chỉ ghi kết quả cho bài giao tương ứng.");
    }
    var metadata = (Map<?, ?>) portal.decode(attempt.getMetadata());
    if (!GameDifficulty.HARD.value().equals(metadata.get("difficulty")) || metadata.get("activity")!=null
        || !(metadata.get("input") instanceof List<?> input) || input.size()!=8
        || new HashSet<>(input).size()!=8
        || input.stream().anyMatch(value -> !(value instanceof Integer n) || n<1 || n>19))
      throw ApplicationException.validationFailed("Hãy hoàn thành thử thách Bubble Sort ở mức Khó.");
    if(!input.equals(portal.decode(challenge.getInputJson())))
      throw ApplicationException.validationFailed("Mảng Bubble Sort không khớp đề máy chủ đã cấp.");
    if (!learningInteractions.existsByUserIdAndClientAttemptIdAndKind(uid, attemptId.toString(), "move")) throw ApplicationException.validationFailed("Lượt Bubble Sort phải có thao tác đổi chỗ.");
  }
}
