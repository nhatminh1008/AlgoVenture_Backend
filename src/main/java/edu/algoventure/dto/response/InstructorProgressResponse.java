package edu.algoventure.dto.response;

import edu.algoventure.enums.AttemptStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class InstructorProgressResponse {
    private InstructorProgressResponse() {}

    public enum Reception { OPEN, EXPIRED, CLOSED, ARCHIVED }
    public enum Timing { NONE, DUE_SOON, OVERDUE }
    public enum Outcome { CORRECT, INCORRECT, BLANK, UNKNOWN }
    public enum ActionVerification { CORRECT, INCORRECT, UNVERIFIED }
    public enum PracticeStatus { NOT_STARTED, STARTED, ATTEMPTED, TIMED_OUT, ABANDONED, GRADED, COMPLETED }

    public record Student(String enrollmentId, String name, String email) {}

    public record StudentReport(String className, Student student, Long score, int quizzesSubmitted,
            int completedItems, int assignedItems, int overdueAssignments, int overdueQuizzes,
            List<AssignmentProgress> assignments, Map<String, List<PracticeCompletion>> assignmentItems,
            List<QuizProgress> quizzes, boolean hasUnverifiedQuizHistory) {}

    public record AssignmentProgress(String id, String title, LocalDate due, Instant cutoff,
            Reception reception, Timing timing, int completedItems, int assignedItems) {}

    public record AssignmentDetail(String className, Student student, AssignmentProgress assignment,
            List<PracticeItem> items, List<PracticeEvidence> practiceEvidence) {}

    public record AssignmentStudent(Student student, AssignmentProgress assignment) {}

    public record PracticeItem(String lessonId, Instant completedAt, Map<String, Object> configuration, Integer score,
            PracticeStatus status, Instant latestAttemptAt, boolean hasAttemptHistory) {}

    public record PracticeCompletion(String lessonId, Instant completedAt, Integer score,
            PracticeStatus status, Instant latestAttemptAt, boolean hasAttemptHistory) {}

    public record PracticeEvidence(String lessonId, int minigameAttempts, int supplementaryAttempts,
            Instant latestReceivedAt, int observations, int correctFirstResponses) {}

    public record PracticeContext(String className, Student student, String assignmentTitle, String lessonId) {}

    public record PracticeHistory(PracticeContext context, Instant completedAt, PracticeEvidence summary,
            ResultPage<PracticeAttempt> attempts) {}

    public record PracticeAttempt(String id, String lessonId, Instant receivedAt, AttemptStatus status,
            boolean supplementary) {}

    public record PracticeAttemptDetail(PracticeContext context, PracticeAttempt attempt, ResultPage<PracticeAction> actions) {}

    public record PracticeAction(int sequence, Integer elapsedMs, String action, Integer index, Integer target,
            boolean undone, ActionVerification verification) {}

    public record QuizProgress(String id, String title, LocalDate due, Instant cutoff,
            Reception reception, Timing timing, boolean applicabilityKnown, QuizStatistics statistics, Integer maxPoints) {}

    public record QuizStatistics(long submissions, Integer latestScore, Integer bestScore, Instant latestSubmittedAt,
            Integer bestPoints) {}

    public record QuizStudent(Student student, QuizProgress quiz) {}

    public record ResultPage<T>(List<T> items, int page, int pages, long total) {}

    public record QuizHistory(String className, Student student, QuizProgress quiz, ResultPage<Attempt> attempts) {}

    public record Attempt(String id, Instant submittedAt, int score, Integer earnedPoints, Integer maxPoints) {}

    public record AttemptDetail(Attempt attempt, List<Answer> answers, boolean hasUnknownAnswers) {}

    public record Answer(String questionId, String prompt, String selectedOption, Outcome outcome) {}

    public record QuizQuestionReport(int latestSubmissions, List<QuestionStatistics> questions) {}

    public record QuestionStatistics(String questionId, String prompt, int comparable, int incorrect, int blank, int unknown) {}
}
