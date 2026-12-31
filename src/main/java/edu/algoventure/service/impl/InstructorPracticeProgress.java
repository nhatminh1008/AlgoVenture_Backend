package edu.algoventure.service.impl;

import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.AcceptedAttemptRepository.AssignmentActivity;
import edu.algoventure.service.ClassroomResults;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.GameChallengeRepository.AssignedPracticeStart;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningAttemptRepository.AssignedPracticeAttempt;
import edu.algoventure.service.CatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static edu.algoventure.dto.response.InstructorProgressResponse.PracticeCompletion;
import static edu.algoventure.dto.response.InstructorProgressResponse.PracticeStatus;
import static edu.algoventure.dto.response.InstructorProgressResponse.StageResult;

@Component
@RequiredArgsConstructor
class InstructorPracticeProgress {
    private final AcceptedAttemptRepository acceptedAttempts;
    private final GameChallengeRepository challenges;
    private final LearningAttemptRepository learningAttempts;

    private record PracticeKey(String userId, String assignmentId, String lessonId) {}

    record PracticeMarks(Map<PracticeKey, AssignmentActivity> receipts, Map<PracticeKey, AssignedPracticeStart> starts,
            Map<PracticeKey, AssignedPracticeAttempt> attempts) {}

    PracticeMarks marks(List<String> userIds, List<String> assignmentIds) {
        if (userIds.isEmpty() || assignmentIds.isEmpty()) return new PracticeMarks(Map.of(), Map.of(), Map.of());
        var receipts = acceptedAttempts.findAssignmentActivity(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var starts = challenges.findAssignedPracticeStarts(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var attempts = learningAttempts.findLatestAssignedPracticeAttempts(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        return new PracticeMarks(receipts, starts, attempts);
    }

    static PracticeCompletion practiceCompletion(String userId, ClassroomResults.Work work, ClassroomResults.Result result, String lessonId,
            Instant completedAt, PracticeMarks marks) {
        AssignedPracticeAttempt latest = null;
        Instant latestAttemptAt = completedAt;
        boolean started = false;
        for (String id : practiceLessonIds(lessonId)) {
            var key = new PracticeKey(userId, work.id(), id);
            var accepted = marks.receipts().get(key);
            var start = marks.starts().get(key);
            var attempt = marks.attempts().get(key);
            if (accepted != null) {
                if (completedAt == null && work.stages().get(lessonId).size() == 1)
                    completedAt = accepted.getFirstGradedAt();
                latestAttemptAt = max(latestAttemptAt, accepted.getLatestGradedAt());
            }
            if (start != null) {
                started = true;
                latestAttemptAt = max(latestAttemptAt, start.getLatestIssuedAt());
            }
            if (attempt != null) {
                if (latest == null || attempt.getLatestAttemptAt().isAfter(latest.getLatestAttemptAt())) latest = attempt;
            }
        }
        if (latest != null) latestAttemptAt = max(latestAttemptAt, latest.getLatestAttemptAt());
        // Only the gradebook merges receipts across official attempts and valid makeups.
        // Issuance and telemetry may describe activity, but never award points.
        var best = result.best().getOrDefault(lessonId, Map.of());
        var passed = result.passed().getOrDefault(lessonId, List.of());
        var stages = work.stages().get(lessonId).stream()
                .map(n -> new StageResult(n, passed.contains(n), best.get(n))).toList();
        boolean done = !stages.isEmpty() && stages.stream().allMatch(StageResult::passed);
        Double score = null;
        if (work.canceled()) score = 0.0;
        else if (!stages.isEmpty() && (result.score() != null || done)
                && (stages.stream().noneMatch(s -> s.passed() && s.score() == null)
                        || "FINAL_LOSS".equals(result.incidentStatus()))) {
            score = stages.stream().mapToDouble(s -> s.score() == null ? 0 : s.score()).average().orElseThrow();
        }
        PracticeStatus status;
        if (done) status = PracticeStatus.COMPLETED;
        else if (!best.isEmpty()) status = PracticeStatus.GRADED;
        else if (latest == null) status = started ? PracticeStatus.STARTED : PracticeStatus.NOT_STARTED;
        else status = switch (AttemptStatus.fromValue(latest.getStatus())) {
            case COMPLETED -> PracticeStatus.ATTEMPTED;
            case TIMED_OUT -> PracticeStatus.TIMED_OUT;
            case ABANDONED -> PracticeStatus.ABANDONED;
            case IN_PROGRESS -> PracticeStatus.STARTED;
        };
        return new PracticeCompletion(lessonId, done ? completedAt : null, score, status, latestAttemptAt, latest != null, stages);
    }

    private static <T extends Comparable<T>> T max(T a, T b) {
        return a == null || b != null && b.compareTo(a) > 0 ? b : a;
    }

    static List<String> practiceLessonIds(String lessonId) {
        var ids = CatalogService.currentLessons(lessonId);
        return ids.size() == 1 ? ids : Stream.concat(Stream.of(lessonId), ids.stream()).toList();
    }
}
