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

    public record Student(String enrollmentId, String userId, String name, String email) {}

    public record StudentReport(String className, Student student, Double score, int quizzesSubmitted,
            int completedItems, int assignedItems, int overdueAssignments, int overdueQuizzes,
            List<AssignmentProgress> assignments, Map<String, List<PracticeCompletion>> assignmentItems,
            List<QuizProgress> quizzes, boolean hasUnverifiedQuizHistory, List<String> unverifiedQuizIds) {}

    public record AssignmentProgress(String id, String title, LocalDate due, Instant cutoff, boolean preciseDeadline,
            Reception reception, Timing timing, int completedItems, int assignedItems,
            Double officialScore, boolean completed, String reason, boolean canceled, Instant submittedAt,
            String incidentStatus, boolean missingScore, int passedStages, int totalStages, boolean replacement,
            String creditedMakeupId, Instant creditedMakeupDueAt, String verifyingMakeupId, boolean canPlay) {}

    public record AssignmentDetail(String className, Student student, AssignmentProgress assignment,
            List<PracticeItem> items, List<PracticeEvidence> practiceEvidence) {}

    public record AssignmentStudent(Student student, AssignmentProgress assignment) {}

    public record StageResult(int stage, boolean passed, Double score) {}

    public record PracticeItem(String lessonId, Instant completedAt, Map<String, Object> configuration, Double score,
            PracticeStatus status, Instant latestAttemptAt, boolean hasAttemptHistory, List<StageResult> stages) {}

    public record PracticeCompletion(String lessonId, Instant completedAt, Double score,
            PracticeStatus status, Instant latestAttemptAt, boolean hasAttemptHistory, List<StageResult> stages) {}

    public record PracticeStatistics(int attempts, int timedAttempts, double totalDurationSeconds,
            Double averageDurationSeconds, long verifiedErrors, int timedOutAttempts, int deviceChanges,
            List<StageStatistics> lessons) {}

    public record StageStatistics(String lessonId, int stage, int attempts, int timedAttempts, double totalDurationSeconds,
            Double averageDurationSeconds, long verifiedErrors, int timedOutAttempts) {}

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

    public record QuizProgress(String id, String title, LocalDate due, Instant cutoff, boolean preciseDeadline,
            Reception reception, Timing timing, boolean applicabilityKnown, QuizStatistics statistics, Integer maxPoints,
            Double officialScore, boolean completed, String reason, boolean canceled,
            Instant submittedAt, String incidentStatus, boolean missingScore, String quizOutcome,
            String creditedMakeupId, Instant creditedMakeupDueAt, boolean replacement, String verifyingMakeupId,
            boolean canPlay) {}

    public record QuizStatistics(long submissions, Double latestScore, Double bestScore, Instant latestSubmittedAt,
            Integer bestPoints) {}

    public record QuizStudent(Student student, QuizProgress quiz) {}

    public record ResultPage<T>(List<T> items, int page, int pages, long total) {}

    public record QuizHistory(String className, Student student, QuizProgress quiz, ResultPage<Attempt> attempts) {}

    public record Attempt(String id, Instant submittedAt, double score, Integer earnedPoints, Integer maxPoints,
            Double durationSeconds, String reason) {}

    public record AttemptDetail(Attempt attempt, List<Answer> answers, boolean hasUnknownAnswers) {}

    public record Answer(String questionId, String prompt, String selectedOption, Outcome outcome,
                         List<String> selectedOptionIds, List<String> selectedOptions) {
        public Answer(String questionId, String prompt, String selectedOption, Outcome outcome) {
            this(questionId, prompt, selectedOption, outcome, List.of(), List.of());
        }
    }

    public record QuizQuestionReport(int latestSubmissions, int submissions, List<QuestionStatistics> questions,
            int manualSubmissions, int automaticSubmissions, Map<String, Integer> submissionReasons,
            int timedSubmissions, double totalDurationSeconds, Double averageDurationSeconds) {}

    public record QuestionStatistics(String questionId, String prompt, int comparable, int incorrect, int blank,
                                     int unknown, int correct, List<OptionStatistics> options) {}

    public record OptionStatistics(String id, String text, boolean correct, int selected) {}
}
