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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        var keys = practiceLessonIds(lessonId).stream().map(id -> new PracticeKey(userId, assignmentId, id)).toList();
        var accepted = keys.stream().map(marks.scores()::get).filter(Objects::nonNull).toList();
        var starts = keys.stream().map(marks.starts()::get).filter(Objects::nonNull).toList();
        var recorded = keys.stream().map(marks.attempts()::get).filter(Objects::nonNull).toList();
        var latest = recorded.stream().max(Comparator.comparing(AssignedPracticeAttempt::getLatestAttemptAt)).orElse(null);
        Integer score = accepted.stream().map(AssignmentLessonScore::getScore).max(Integer::compareTo).orElse(null);
        if (score == null) {
            score = Stream.concat(starts.stream().map(AssignedPracticeStart::getScore),
                            recorded.stream().map(AssignedPracticeAttempt::getLegacyScore))
                    .filter(Objects::nonNull).max(Integer::compareTo).orElse(null);
        }
        Instant latestAttemptAt = Stream.of(Stream.of(completedAt, latest == null ? null : latest.getLatestAttemptAt()),
                        accepted.stream().map(AssignmentLessonScore::getLatestGradedAt),
                        starts.stream().flatMap(row -> Stream.of(row.getLatestIssuedAt(), row.getLatestGradedAt())))
                .flatMap(Function.identity()).filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
        PracticeStatus status;
        if (completedAt != null) status = PracticeStatus.COMPLETED;
        else if (score != null) status = PracticeStatus.GRADED;
        else if (latest == null) status = starts.isEmpty() ? PracticeStatus.NOT_STARTED : PracticeStatus.STARTED;
        else status = switch (AttemptStatus.fromValue(latest.getStatus())) {
            case COMPLETED -> PracticeStatus.ATTEMPTED;
            case TIMED_OUT -> PracticeStatus.TIMED_OUT;
            case ABANDONED -> PracticeStatus.ABANDONED;
            case IN_PROGRESS -> PracticeStatus.STARTED;
        };
        return new PracticeCompletion(lessonId, completedAt, score, status, latestAttemptAt, latest != null);
    }

    static List<String> practiceLessonIds(String lessonId) {
        return Stream.concat(Stream.of(lessonId), CatalogService.currentLessons(lessonId).stream()).distinct().toList();
    }
}
