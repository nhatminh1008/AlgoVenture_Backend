package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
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
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.model.Classroom;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.GameProgressService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.SearchChallengeService;
import edu.algoventure.service.CollectionChallengeService;
import edu.algoventure.service.GraphChallengeService;
import edu.algoventure.service.SortChallengeService;
import edu.algoventure.service.LinkedRouteChallengeService;
import edu.algoventure.service.TreeTraversalChallengeService;
import edu.algoventure.service.TreeWorkChallengeService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
    private final AccountRepository accounts;
    private final AlgorithmRepository algorithms;
    private final AssignmentRepository assignments;
    private final ClassroomRepository classrooms;
    private final CompletionRecordRepository completions;
    private final AcceptedAttemptRepository acceptedAttempts;
    private final GameChallengeRepository challenges;
    private final LearningAttemptRepository learningAttempts;
    private final LearningInteractionRepository learningInteractions;
    private final SearchChallengeService searchChallenges;
    private final CollectionChallengeService collectionChallenges;
    private final GraphChallengeService graphChallenges;
    private final SortChallengeService sortChallenges;
    private final LinkedRouteChallengeService linkedRoutes;
    private final TreeTraversalChallengeService treeTraversals;
    private final TreeWorkChallengeService treeWork;

    @Override
    public void complete(String userId, CompleteLessonRequest request) {
        String lessonId = request.getLessonId();
        String assignmentId = request.getAssignmentId();
        String attemptId = request.getClientAttemptId().toString();
        int stage = request.getStage();
        if (!portal.catalog().isCurrent(lessonId)) throw new ResourceNotFoundException();

        // Serialize receipt checks, evidence reads and award writes for this learner.
        accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
        if (alreadyAccepted(userId, attemptId, lessonId, stage, assignmentId)) return;

        var assignment = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId);
        boolean custom = assignment != null && usesCustomGameplay(lessonId, assignment.getLessonConfigs());
        if (searchChallenges.supports(lessonId)) searchChallenges.verify(userId, request);
        if (CollectionTrace.supports(lessonId)) collectionChallenges.verify(userId, request);
        if (GraphTrace.supports(lessonId)) graphChallenges.verify(userId, request);
        if (SortTrace.supports(lessonId)) sortChallenges.verify(userId, request);
        if (linkedRoutes.supports(lessonId)) linkedRoutes.verify(userId, request);
        if (treeTraversals.supports(lessonId)) treeTraversals.verify(userId, request);
        if (TreeWorkTrace.supports(lessonId)) treeWork.verify(userId, request);
        Instant completedAt = null;
        if (custom) {
            completeCustomAssignment(userId, assignmentId, lessonId, attemptId, stage);
        } else {
            completedAt = completeStandardLesson(userId, assignmentId, lessonId, attemptId, stage);
        }
        acceptedAttempts.save(AcceptedAttempt.accepted(userId, attemptId, lessonId, stage, assignmentId,
                custom ? null : portal.id(), completedAt));
    }

    private boolean alreadyAccepted(String userId, String attemptId, String lessonId, int stage, String assignmentId) {
        var previous = acceptedAttempts.findById(new AcceptedAttemptId(userId, attemptId));
        if (previous.isEmpty()) return false;
        var accepted = previous.get();
        if (!accepted.getLessonId().equals(lessonId) || accepted.getStage() != stage
                || accepted.isReceiptRecorded() && !Objects.equals(accepted.getAssignmentId(), assignmentId)) {
            throw ApplicationException.validationFailed("Mã lượt chơi đã được dùng với cấu hình khác.");
        }
        // Practice-only legacy rows have unknown assignment provenance, matching the old retry rule.
        return true;
    }

    private Instant completeStandardLesson(String userId, String assignmentId, String lessonId, String attemptId, int stage) {
        if (CatalogService.currentLessons(lessonId).size() > 1) {
            throw ApplicationException.validationFailed("Hãy hoàn thành đủ ba thao tác của bài học này.");
        }
        var lesson = publishedLesson(lessonId);
        boolean linked = lessonId.startsWith("linked-");
        if (!linked && stage != 1) throw ApplicationException.validationFailed("Chặng học không hợp lệ.");
        if ("bubble".equals(lessonId)) verifyBubbleCompletion(userId, attemptId, assignmentId, false);

        var completion = loadCompletion(userId);
        requirePrerequisites(lesson, completion);
        if (linked && !completion.hasPreviousLinkedStages(lessonId, stage)) {
            throw ApplicationException.validationFailed("Hãy hoàn thành chặng trước của bài học.");
        }

        var now = Instant.now();
        var completedAt = linked ? now.truncatedTo(ChronoUnit.MICROS) : now;
        if (!completion.isComplete(lessonId) && !completion.hasLinkedStage(lessonId, stage)) {
            completions.save(new CompletionRecord(portal.id(), userId, lessonId, stage, completedAt));
            completion.add(lessonId, stage, completedAt);
        }
        boolean finished = completion.isComplete(lessonId);
        if (linked)
            progress.recordAcceptedLinkedAttempt(userId, lessonId, completion.linkedProgress(lessonId), completedAt);
        else progress.recordAcceptedAttempt(userId, lessonId, stage, finished, completedAt);
        if (finished) updateAssignments(userId, lessonId, completion);
        return completedAt;
    }

    private void completeCustomAssignment(String userId, String assignmentId, String lessonId, String attemptId, int stage) {
        requirePrerequisites(publishedLesson(lessonId), loadCompletion(userId));
        if (stage != 1) throw ApplicationException.validationFailed("Chặng của bài giao không hợp lệ.");
        if ("bubble".equals(lessonId)) verifyBubbleCompletion(userId, attemptId, assignmentId, true);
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
        completions.findAllByUserIdOrderByLessonIdAscStageAsc(userId)
                .forEach(row -> snapshot.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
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
        // Hold classroom locks before assignment locks for the automatic award path.
        var activeClasses = classrooms.lockActiveForLearner(userId).stream().map(Classroom::getId).toList();
        if (activeClasses.isEmpty()) return;
        for (var assignment : assignments.lockActiveForLearner(userId, AssignmentStatus.ACTIVE, activeClasses)) {
            if (assignment.getDue() != null && today.isAfter(assignment.getDue())) continue;
            var ids = portal.decode(assignment.getLessonIds(), new TypeReference<List<String>>() {
            });
            var custom = portal.decode(assignment.getLessonConfigs(), new TypeReference<Map<String, JsonNode>>() {
            });
            for (String assignedLesson : ids) {
                var required = CatalogService.currentLessons(assignedLesson);
                if (required.stream().anyMatch(id -> usesCustomGameplay(id, custom))) continue;
                boolean finished = assignedLesson.equals(lessonId)
                        || required.contains(lessonId) && required.stream().allMatch(completion::isComplete);
                if (finished) completeAssignment(assignment.getId(), userId, assignedLesson);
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

    private boolean completeAssignment(String assignmentId, String userId, String lessonId) {
        var existing = completions.findByAssignmentIdAndUserIdAndLessonId(assignmentId, userId, lessonId);
        if (existing.isPresent() && existing.get().isAwardRecorded()) return false;
        var completedAt = Instant.now();
        if (existing.isPresent()) existing.get().recordAssignmentAward(completedAt);
        else completions.save(CompletionRecord.assignment(portal.id(), assignmentId, userId, lessonId, completedAt));
        return true;
    }

    private void verifyBubbleCompletion(String userId, String attemptId, String assignmentId, boolean custom) {
        var attempt = learningAttempts.findById(new LearningAttemptId(userId, attemptId))
                .filter(log -> log.getStatus() == AttemptStatus.COMPLETED && "bubble".equals(log.getLessonId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
        var challenge = challenges.findById(attemptId)
                .filter(row -> "bubble".equals(row.getLessonId()) && userId.equals(row.getUserId()) && Objects.equals(row.getAssignmentId(), assignmentId))
                .orElseThrow(() -> ApplicationException.validationFailed("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ."));
        var metadata = (Map<?, ?>) portal.decode(attempt.getMetadata());
        var source = assignmentId == null ? PracticeSource.MAP : PracticeSource.CLASSROOM;
        if (!"bubble-v1".equals(metadata.get("engineVersion")) || !"play".equals(metadata.get("mode"))
                || !source.value().equals(metadata.get("source")) || !Objects.equals(assignmentId, metadata.get("assignmentId"))
                || metadata.get("activity") != null || !challenge.getDifficulty().equals(metadata.get("difficulty"))
                || !(metadata.get("input") instanceof List<?> input) || !input.equals(portal.decode(challenge.getInputJson()))) {
            throw ApplicationException.validationFailed("Nhật ký Bubble Sort không khớp đề máy chủ đã cấp.");
        }
        if (custom) return;

        if (!GameDifficulty.HARD.value().equals(challenge.getDifficulty()) || input.size() != 8
                || new HashSet<>(input).size() != 8
                || input.stream().anyMatch(value -> !(value instanceof Integer n) || n < 1 || n > 19)) {
            throw ApplicationException.validationFailed("Hãy hoàn thành thử thách Bubble Sort ở mức Khó.");
        }
        if (!learningInteractions.existsByUserIdAndClientAttemptIdAndKind(userId, attemptId, "move")) {
            throw ApplicationException.validationFailed("Lượt Bubble Sort phải có thao tác đổi chỗ.");
        }
    }
}
