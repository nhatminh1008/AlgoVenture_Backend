package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Quiz;
import edu.algoventure.service.ClassroomResults;
import edu.algoventure.service.PortalService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static edu.algoventure.dto.response.InstructorProgressResponse.*;

final class InstructorProgressRules {
    private static final Duration DUE_SOON = Duration.ofHours(72);

    private InstructorProgressRules() {}

    static List<String> lessonIds(PortalService portal, Assignment assignment) {
        return portal.decode(assignment.getLessonIds(), new TypeReference<List<String>>() {})
                .stream().distinct().toList();
    }

    static Instant completedAt(CompletionRecord row) {
        // Imported progress is not a classroom award or proof of a submission.
        return row.isAwardRecorded() ? row.getCompletedAt() : null;
    }

    static Map<String, Instant> completionTimes(List<CompletionRecord> rows) {
        return rows.stream().filter(row -> completedAt(row) != null)
                .collect(Collectors.toMap(CompletionRecord::getLessonId, InstructorProgressRules::completedAt));
    }

    static boolean applies(Quiz quiz, boolean archivedClass) {
        return !archivedClass && quiz.getArchivedAt() == null && quiz.getStatus() == QuizStatus.PUBLISHED;
    }

    static Reception reception(Assignment assignment, boolean archivedClass, Instant now) {
        return reception(archivedClass || assignment.getArchivedAt() != null,
                assignment.getStatus() == AssignmentStatus.CLOSED, assignment.getDue(), assignment.getDueTime(), now);
    }

    static Reception reception(Quiz quiz, boolean archivedClass, Instant now) {
        return reception(archivedClass || quiz.getArchivedAt() != null,
                quiz.getStatus() != QuizStatus.PUBLISHED, quiz.getDue(), quiz.getDueTime(), now);
    }

    private static Reception reception(boolean archived, boolean closed, LocalDate due, LocalTime dueTime, Instant now) {
        if (archived) return Reception.ARCHIVED;
        if (closed) return Reception.CLOSED;
        return ClassroomDeadline.expired(due, dueTime, now) ? Reception.EXPIRED : Reception.OPEN;
    }

    static boolean upcoming(ClassroomResults.Result row, Instant now) {
        return row.canPlay() && (!row.completed() || row.replacement())
                && row.dueAt() != null && now.isBefore(row.dueAt());
    }

    static Timing timing(ClassroomResults.Result row, Reception reception, Instant now) {
        // Expiry itself takes away access. Only future deadlines require an available attempt.
        boolean outstanding = reception == Reception.EXPIRED ? !row.completed() : upcoming(row, now);
        return timing(outstanding, reception, row.dueAt(), now);
    }

    static Timing timing(boolean outstanding, Reception reception, Instant cutoff, Instant now) {
        if (!outstanding) return Timing.NONE;
        if (reception == Reception.EXPIRED) return Timing.OVERDUE;
        if (reception == Reception.OPEN && cutoff != null && !now.plus(DUE_SOON).isBefore(cutoff)) return Timing.DUE_SOON;
        return Timing.NONE;
    }

    static Long averageBest(List<Integer> scores) {
        var average = scores.stream().mapToInt(Integer::intValue).average();
        return average.isPresent() ? Math.round(average.getAsDouble()) : null;
    }
}
