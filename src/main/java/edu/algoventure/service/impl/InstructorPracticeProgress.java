package edu.algoventure.service.impl;

import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.AcceptedAttemptRepository.AssignmentLessonScore;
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

@Component
@RequiredArgsConstructor
class InstructorPracticeProgress {
    private final AcceptedAttemptRepository acceptedAttempts;
    private final GameChallengeRepository challenges;
    private final LearningAttemptRepository learningAttempts;

    private record PracticeKey(String userId, String assignmentId, String lessonId) {}

    record PracticeMarks(Map<PracticeKey, AssignmentLessonScore> scores, Map<PracticeKey, AssignedPracticeStart> starts,
            Map<PracticeKey, AssignedPracticeAttempt> attempts) {}

    PracticeMarks marks(List<String> userIds, List<String> assignmentIds) {
        if (userIds.isEmpty() || assignmentIds.isEmpty()) return new PracticeMarks(Map.of(), Map.of(), Map.of());
        var scores = acceptedAttempts.findBestAssignmentScores(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var starts = challenges.findAssignedPracticeStarts(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var attempts = learningAttempts.findLatestAssignedPracticeAttempts(userIds, assignmentIds).stream()
                .collect(Collectors.toMap(
                        row -> new PracticeKey(row.getUserId(), row.getAssignmentId(), row.getLessonId()), Function.identity()));
        return new PracticeMarks(scores, starts, attempts);
    }

    static PracticeCompletion practiceCompletion(String userId, String assignmentId, String lessonId,
            Instant completedAt, PracticeMarks marks) {
        AssignedPracticeAttempt latest = null;
        Integer score = null, fallbackScore = null;
        Instant latestAttemptAt = completedAt;
        boolean started = false;
        for (String id : practiceLessonIds(lessonId)) {
            var key = new PracticeKey(userId, assignmentId, id);
            var accepted = marks.scores().get(key);
            var start = marks.starts().get(key);
            var attempt = marks.attempts().get(key);
            if (accepted != null) {
                score = max(score, accepted.getScore());
                latestAttemptAt = max(latestAttemptAt, accepted.getLatestGradedAt());
            }
            if (start != null) {
                started = true;
                fallbackScore = max(fallbackScore, start.getScore());
                latestAttemptAt = max(latestAttemptAt, max(start.getLatestIssuedAt(), start.getLatestGradedAt()));
            }
            if (attempt != null) {
                fallbackScore = max(fallbackScore, attempt.getLegacyScore());
                if (latest == null || attempt.getLatestAttemptAt().isAfter(latest.getLatestAttemptAt())) latest = attempt;
            }
        }
        if (score == null) score = fallbackScore;
        if (latest != null) latestAttemptAt = max(latestAttemptAt, latest.getLatestAttemptAt());
        PracticeStatus status;
        if (completedAt != null) status = PracticeStatus.COMPLETED;
        else if (score != null) status = PracticeStatus.GRADED;
        else if (latest == null) status = started ? PracticeStatus.STARTED : PracticeStatus.NOT_STARTED;
        else status = switch (AttemptStatus.fromValue(latest.getStatus())) {
            case COMPLETED -> PracticeStatus.ATTEMPTED;
            case TIMED_OUT -> PracticeStatus.TIMED_OUT;
            case ABANDONED -> PracticeStatus.ABANDONED;
            case IN_PROGRESS -> PracticeStatus.STARTED;
        };
        return new PracticeCompletion(lessonId, completedAt, score, status, latestAttemptAt, latest != null);
    }

    private static <T extends Comparable<T>> T max(T a, T b) {
        return a == null || b != null && b.compareTo(a) > 0 ? b : a;
    }

    static List<String> practiceLessonIds(String lessonId) {
        var ids = CatalogService.currentLessons(lessonId);
        return ids.size() == 1 ? ids : Stream.concat(Stream.of(lessonId), ids.stream()).toList();
    }
}
