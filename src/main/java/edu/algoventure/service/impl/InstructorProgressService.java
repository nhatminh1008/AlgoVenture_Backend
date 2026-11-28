package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.QuizQuestionResponse;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.enums.UserRole;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.LearningInteraction;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizAttempt;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.AcceptedAttemptRepository.AssignmentLessonScore;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.EnrollmentRepository.ReportStudent;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.GameChallengeRepository.AssignedPracticeStart;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningAttemptRepository.AssignedPracticeAttempt;
import edu.algoventure.repository.LearningAttemptRepository.ClassroomPractice;
import edu.algoventure.repository.LearningAttemptRepository.PracticeAttemptRow;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizAttemptRepository.QuizStatisticsRow;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.PortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static edu.algoventure.dto.response.InstructorProgressResponse.*;
import static edu.algoventure.service.impl.InstructorProgressRules.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
@RequiredArgsConstructor
public class InstructorProgressService {
    private static final int PAGE_SIZE = 10;
    private static final int PRACTICE_ACTION_PAGE_SIZE = 30;
    private static final Pattern ACTION_CODE = Pattern.compile("[a-z][a-z0-9_-]{0,39}");

    private final PortalService portal;
    private final AccountService accounts;
    private final EnrollmentRepository enrollments;
    private final AssignmentRepository assignments;
    private final CompletionRecordRepository completions;
    private final AcceptedAttemptRepository acceptedAttempts;
    private final QuizRepository quizzes;
    private final QuizAttemptRepository attempts;
    private final LearningAttemptRepository learningAttempts;
    private final LearningInteractionRepository learningInteractions;
    private final GameChallengeRepository challenges;

    public StudentReport student(Authentication auth, String classId, String enrollmentId, String quizId) {
        var classroom = ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var now = Instant.now();
        boolean archived = classroom.getArchivedAt() != null;
        var assigned = assignments.findStudentAssignments(classId, student.getUserId(), false);
        var assignmentIds = assigned.stream().map(Assignment::getId).toList();
        var records = assignmentIds.isEmpty() ? Map.<String, List<CompletionRecord>>of()
                : completions.findAllByAssignmentIdInAndUserIdIn(assignmentIds, List.of(student.getUserId())).stream()
                        .collect(Collectors.groupingBy(CompletionRecord::getAssignmentId));
        var practiceMarks = practiceMarks(student.getUserId(), assignmentIds);
        var practice = new ArrayList<AssignmentProgress>();
        var assignmentItems = new LinkedHashMap<String, List<PracticeCompletion>>();
        for (var assignment : assigned) {
            var lessons = lessonIds(portal, assignment);
            var completed = completionTimes(records.getOrDefault(assignment.getId(), List.of()));
            practice.add(assignmentProgress(assignment, lessons, completed, archived, now));
            assignmentItems.put(assignment.getId(), lessons.stream()
                    .map(id -> practiceCompletion(assignment.getId(), id, completed.get(id), practiceMarks)).toList());
        }
        var classQuizzes = quizzes.findAllByClassIdInOrderByCreatedAt(List.of(classId)).stream()
                .filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT && quiz.includesRecipient(student.getUserId())).toList();
        var stats = statistics(classQuizzes.stream().map(Quiz::getId).toList(), List.of(student.getUserId()),
                QuizStatisticsRow::getQuizId);
        var results = classQuizzes.stream().map(quiz -> quizProgress(quiz, stats.get(quiz.getId()), archived, now)).toList();
        var scores = results.stream().map(quiz -> quiz.statistics().bestScore()).filter(Objects::nonNull).toList();
        return new StudentReport(classroom.getName(), studentIdentity(student), averageBest(scores), scores.size(),
                practice.stream().mapToInt(AssignmentProgress::completedItems).sum(),
                practice.stream().mapToInt(AssignmentProgress::assignedItems).sum(),
                (int) practice.stream().filter(assignment -> assignment.timing() == Timing.OVERDUE).count(),
                (int) results.stream().filter(quiz -> quiz.timing() == Timing.OVERDUE).count(), practice, assignmentItems,
                results.stream().filter(quiz -> quiz.applicabilityKnown() || quiz.id().equals(quizId)).toList(),
                results.stream().anyMatch(quiz -> !quiz.applicabilityKnown()));
    }

    public AssignmentDetail assignment(Authentication auth, String classId, String enrollmentId, String assignmentId) {
        var scope = studentAssignment(auth, classId, enrollmentId, assignmentId);
        var student = scope.student();
        var assignment = scope.assignment();
        var completed = completionTimes(completions.findAllByAssignmentIdInAndUserIdIn(
                List.of(assignmentId), List.of(student.getUserId())));
        var lessonIds = lessonIds(portal, assignment);
        var configurations = portal.decode(assignment.getLessonConfigs(),
                new TypeReference<Map<String, Map<String, Object>>>() {});
        var practiceMarks = practiceMarks(student.getUserId(), List.of(assignmentId));
        var items = lessonIds.stream().map(id -> {
            var progress = practiceCompletion(assignmentId, id, completed.get(id), practiceMarks);
            return new PracticeItem(id, progress.completedAt(), configurations.getOrDefault(id, Map.of()), progress.score(),
                    progress.status(), progress.latestAttemptAt(), progress.hasAttemptHistory());
        }).toList();
        var practice = learningAttempts.findClassroomPractice(classId, assignmentId, student.getUserId());
        var evidence = lessonIds.stream().map(id -> practiceEvidence(id, practice))
                .filter(row -> row.minigameAttempts() > 0 || row.supplementaryAttempts() > 0).toList();
        return new AssignmentDetail(scope.classroom().getName(), studentIdentity(student),
                assignmentProgress(assignment, lessonIds, completed, scope.classroom().getArchivedAt() != null, Instant.now()),
                items, evidence);
    }

    public ResultPage<AssignmentStudent> assignmentResults(Authentication auth, String classId, String assignmentId,
            int page, String query) {
        var classroom = ownedClass(auth, classId);
        var assignment = assignments.findReportAssignment(assignmentId, classId).orElseThrow(ResourceNotFoundException::new);
        var recipients = enrollments.findReportAssignmentRecipients(classId, assignmentId,
                query.strip().toLowerCase(Locale.ROOT), pageRequest(page));
        var userIds = recipients.map(ReportStudent::getUserId).getContent();
        var records = userIds.isEmpty() ? Map.<String, List<CompletionRecord>>of()
                : completions.findAllByAssignmentIdInAndUserIdIn(List.of(assignmentId), userIds).stream()
                        .collect(Collectors.groupingBy(CompletionRecord::getUserId));
        var lessons = lessonIds(portal, assignment);
        var now = Instant.now();
        boolean archivedClass = classroom.getArchivedAt() != null;
        return resultPage(recipients.map(student -> new AssignmentStudent(studentIdentity(student),
                assignmentProgress(assignment, lessons, completionTimes(records.getOrDefault(student.getUserId(), List.of())),
                        archivedClass, now))));
    }

    public PracticeHistory practiceHistory(Authentication auth, String classId, String enrollmentId,
            String assignmentId, String lessonId, int page) {
        var scope = practiceLesson(auth, classId, enrollmentId, assignmentId, lessonId);
        String userId = scope.student().getUserId();
        var attempts = learningAttempts.findPracticeAttempts(userId, assignmentId, practiceLessonIds(lessonId),
                pageRequest(page)).map(InstructorProgressService::practiceAttemptHeader);
        var completed = completions.findByAssignmentIdAndUserIdAndLessonId(assignmentId, userId, lessonId)
                .map(InstructorProgressRules::completedAt).orElse(null);
        var summary = practiceEvidence(lessonId, learningAttempts.findClassroomPractice(classId, assignmentId, userId));
        return new PracticeHistory(scope.practiceContext(lessonId), completed, summary, resultPage(attempts));
    }

    public PracticeAttemptDetail practiceAttempt(Authentication auth, String classId, String enrollmentId,
            String assignmentId, String lessonId, String attemptId, int page) {
        var scope = practiceLesson(auth, classId, enrollmentId, assignmentId, lessonId);
        String userId = scope.student().getUserId();
        var attempt = learningAttempts.findPracticeAttempt(userId, assignmentId, practiceLessonIds(lessonId), attemptId)
                .orElseThrow(ResourceNotFoundException::new);
        var actions = learningInteractions.findAllByUserIdAndClientAttemptIdAndKindInOrderBySequenceNo(
                userId, attemptId, List.of("action", "move"), pageRequest(page, PRACTICE_ACTION_PAGE_SIZE))
                .map(row -> practiceAction(row, attempt.getLessonId()));
        return new PracticeAttemptDetail(scope.practiceContext(lessonId), practiceAttemptHeader(attempt), resultPage(actions));
    }

    private StudentAssignmentScope studentAssignment(Authentication auth, String classId, String enrollmentId, String assignmentId) {
        var classroom = ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var assignment = assignments.findStudentAssignment(assignmentId, classId, student.getUserId())
                .orElseThrow(ResourceNotFoundException::new);
        return new StudentAssignmentScope(classroom, student, assignment);
    }

    private StudentAssignmentScope practiceLesson(Authentication auth, String classId, String enrollmentId,
            String assignmentId, String lessonId) {
        var scope = studentAssignment(auth, classId, enrollmentId, assignmentId);
        if (!lessonIds(portal, scope.assignment()).contains(lessonId)) throw new ResourceNotFoundException();
        return scope;
    }

    private record StudentAssignmentScope(ClassroomResponse classroom, ReportStudent student, Assignment assignment) {
        private PracticeContext practiceContext(String lessonId) {
            return new PracticeContext(classroom.getName(), studentIdentity(student), assignment.getTitle(), lessonId);
        }
    }

    private record PracticeKey(String assignmentId, String lessonId) {}

    private record PracticeMarks(Map<PracticeKey, AssignmentLessonScore> scores, Map<PracticeKey, AssignedPracticeStart> starts,
            Map<PracticeKey, AssignedPracticeAttempt> attempts) {}

    private PracticeMarks practiceMarks(String userId, List<String> assignmentIds) {
        if (assignmentIds.isEmpty()) return new PracticeMarks(Map.of(), Map.of(), Map.of());
        var scores = acceptedAttempts.findBestAssignmentScores(userId, assignmentIds).stream()
                .collect(Collectors.toMap(row -> new PracticeKey(row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var starts = challenges.findAssignedPracticeStarts(userId, assignmentIds).stream()
                .collect(Collectors.toMap(row -> new PracticeKey(row.getAssignmentId(), row.getLessonId()), Function.identity()));
        var attempts = learningAttempts.findLatestAssignedPracticeAttempts(userId, assignmentIds).stream()
                .collect(Collectors.toMap(row -> new PracticeKey(row.getAssignmentId(), row.getLessonId()), Function.identity()));
        return new PracticeMarks(scores, starts, attempts);
    }

    private PracticeCompletion practiceCompletion(String assignmentId, String lessonId, Instant completedAt, PracticeMarks marks) {
        var keys = practiceLessonIds(lessonId).stream().map(id -> new PracticeKey(assignmentId, id)).toList();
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

    private static List<String> practiceLessonIds(String lessonId) {
        return Stream.concat(Stream.of(lessonId), CatalogService.currentLessons(lessonId).stream()).distinct().toList();
    }

    private static PracticeEvidence practiceEvidence(String lessonId, List<ClassroomPractice> practice) {
        var included = practiceLessonIds(lessonId);
        int minigames = 0, supplementary = 0, observations = 0, correct = 0;
        Instant latest = null;
        for (var row : practice) {
            if (!included.contains(row.getLessonId())) continue;
            minigames += row.getMinigameAttempts();
            supplementary += row.getSupplementaryAttempts();
            observations += row.getObservations();
            correct += row.getCorrectFirstResponses();
            var received = row.getLatestReceivedAt();
            if (latest == null || received.isAfter(latest)) latest = received;
        }
        return new PracticeEvidence(lessonId, minigames, supplementary, latest, observations, correct);
    }

    private static PracticeAttempt practiceAttemptHeader(PracticeAttemptRow row) {
        return new PracticeAttempt(row.getId(), row.getLessonId(), row.getReceivedAt(),
                AttemptStatus.fromValue(row.getStatus()), row.isSupplementary());
    }

    private PracticeAction practiceAction(LearningInteraction row, String lessonId) {
        var event = practiceLog(row.getRawEvent());
        var evaluation = practiceLog(row.getEvaluation());
        boolean bubbleMove = "bubble".equals(lessonId) && "move".equals(row.getKind());
        String action = bubbleMove ? "swap" : event.path("action").asText("");
        Integer target = integerValue(event.path(bubbleMove ? "targetIndex" : "target"));
        Integer index = bubbleMove ? bubbleStartIndex(event, evaluation) : integerValue(event.path("index"));
        var serverVerified = evaluation.path("serverVerified");
        boolean verified = serverVerified.isBoolean() ? serverVerified.booleanValue() : bubbleMove;
        var correct = evaluation.path("correct");
        var verification = verified && correct.isBoolean()
                ? (correct.booleanValue() ? ActionVerification.CORRECT : ActionVerification.INCORRECT)
                : ActionVerification.UNVERIFIED;
        return new PracticeAction(row.getSequenceNo(), integerValue(event.path("elapsedMs")),
                ACTION_CODE.matcher(action).matches() ? action : null, index, target,
                "undone".equals(event.path("clientOutcome").asText()), verification);
    }

    private JsonNode practiceLog(String value) {
        try {
            var event = portal.decode(value, JsonNode.class);
            return event == null ? MissingNode.getInstance() : event;
        } catch (IllegalStateException invalidLegacyLog) {
            return MissingNode.getInstance();
        }
    }

    private static Integer bubbleStartIndex(JsonNode event, JsonNode evaluation) {
        Integer itemId = integerValue(event.path("itemId"));
        var items = evaluation.path("before").path("items");
        if (!items.isArray()) items = event.path("before").path("items");
        if (itemId == null || !items.isArray()) return null;
        for (int index = 0; index < items.size(); index++) {
            if (itemId.equals(integerValue(items.get(index).path("id")))) return index;
        }
        return null;
    }

    private static Integer integerValue(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToInt() ? node.intValue() : null;
    }

    public ResultPage<QuizStudent> quizResults(Authentication auth, String classId, String quizId, int page, String query) {
        var classroom = ownedClass(auth, classId);
        var quiz = quiz(classId, quizId);
        var members = enrollments.findReportQuizRecipients(classId, quizId, query.strip().toLowerCase(Locale.ROOT), pageRequest(page));
        var stats = statistics(List.of(quizId),
                members.stream().map(ReportStudent::getUserId).toList(), QuizStatisticsRow::getUserId);
        var now = Instant.now();
        return resultPage(members.map(student -> new QuizStudent(studentIdentity(student),
                quizProgress(quiz, stats.get(student.getUserId()), classroom.getArchivedAt() != null, now))));
    }

    public QuizHistory quizHistory(Authentication auth, String classId, String enrollmentId, String quizId, int page) {
        var classroom = ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var quiz = quiz(classId, quizId);
        if (!quiz.includesRecipient(student.getUserId())) throw new ResourceNotFoundException();
        var stats = statistics(List.of(quizId), List.of(student.getUserId()), QuizStatisticsRow::getQuizId);
        var history = attempts.findAttemptHeaders(quizId, student.getUserId(), pageRequest(page))
                .map(row -> new Attempt(row.getId(), row.getSubmittedAt().toInstant(), row.getScore()));
        return new QuizHistory(classroom.getName(), studentIdentity(student),
                quizProgress(quiz, stats.get(quizId), classroom.getArchivedAt() != null, Instant.now()), resultPage(history));
    }

    public AttemptDetail attempt(Authentication auth, String classId, String enrollmentId, String quizId, String attemptId) {
        ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var quiz = quiz(classId, quizId);
        if (!quiz.includesRecipient(student.getUserId())) throw new ResourceNotFoundException();
        var attempt = attempts.findByIdAndQuizIdAndUserId(attemptId, quizId, student.getUserId())
                .orElseThrow(ResourceNotFoundException::new);
        return review(attempt, questions(quiz));
    }

    public QuizQuestionReport quizQuestions(Authentication auth, String classId, String quizId) {
        ownedClass(auth, classId);
        var questions = questions(quiz(classId, quizId));
        var latest = attempts.findLatestClassAttempts(classId, quizId, UserRole.LEARNER.code());
        var counts = new LinkedHashMap<String, EnumMap<Outcome, Integer>>();
        questions.forEach(question -> counts.putIfAbsent(question.getId(), new EnumMap<>(Outcome.class)));
        for (var attempt : latest) {
            for (var answer : review(attempt, questions).answers()) {
                var outcomes = counts.get(answer.questionId());
                if (outcomes != null) outcomes.merge(answer.outcome(), 1, Integer::sum);
            }
        }
        var results = questions.stream().map(question -> {
            var outcomes = counts.get(question.getId());
            int incorrect = outcomes.getOrDefault(Outcome.INCORRECT, 0);
            int blank = outcomes.getOrDefault(Outcome.BLANK, 0);
            return new QuestionStatistics(question.getId(), question.getPrompt(),
                    incorrect + blank + outcomes.getOrDefault(Outcome.CORRECT, 0), incorrect, blank,
                    outcomes.getOrDefault(Outcome.UNKNOWN, 0));
        }).sorted(Comparator.comparingInt(QuestionStatistics::incorrect).reversed()).toList();
        return new QuizQuestionReport(latest.size(), results);
    }

    private List<QuizQuestionResponse> questions(Quiz quiz) {
        return portal.decode(quiz.getQuestions(), new TypeReference<List<QuizQuestionResponse>>() {});
    }

    private AttemptDetail review(QuizAttempt attempt, List<QuizQuestionResponse> questions) {
        var saved = new LinkedHashMap<String, JsonNode>();
        JsonNode result;
        try {
            result = portal.decode(attempt.getResult(), JsonNode.class);
        } catch (IllegalStateException invalidLegacyResult) {
            result = null;
        }
        boolean usable = result != null && result.path("answers").isArray()
                && (!result.hasNonNull("assignmentId") || attempt.getQuizId().equals(result.path("assignmentId").asText()))
                && (!result.hasNonNull("id") || attempt.getId().equals(result.path("id").asText()));
        if (usable) {
            for (JsonNode answer : result.path("answers")) {
                if (!answer.path("questionId").isTextual() || answer.path("questionId").asText().isBlank()) continue;
                String id = answer.path("questionId").asText();
                saved.put(id, saved.containsKey(id) ? null : answer.get("selectedIndex"));
            }
        }
        var answers = new ArrayList<Answer>();
        for (var question : questions) {
            answers.add(answer(question, saved.remove(question.getId())));
        }
        saved.keySet().forEach(id -> answers.add(new Answer(id, null, null, Outcome.UNKNOWN)));
        boolean inconsistent = usable && result.path("correctCount").isIntegralNumber()
                && answers.stream().noneMatch(answer -> answer.outcome() == Outcome.UNKNOWN)
                && answers.stream().filter(answer -> answer.outcome() == Outcome.CORRECT).count()
                    != result.path("correctCount").asLong();
        if (inconsistent) {
            answers.replaceAll(answer -> answer.outcome() == Outcome.BLANK ? answer
                    : new Answer(answer.questionId(), answer.prompt(), answer.selectedOption(), Outcome.UNKNOWN));
        }
        boolean incomplete = !usable || answers.isEmpty() || inconsistent
                || (result.path("total").isIntegralNumber() && result.path("total").asInt() != questions.size())
                || answers.stream().anyMatch(answer -> answer.outcome() == Outcome.UNKNOWN);
        return new AttemptDetail(new Attempt(attempt.getId(), attempt.getSubmittedAt().toInstant(), attempt.getScore()),
                answers, incomplete);
    }

    private Answer answer(QuizQuestionResponse question, JsonNode selection) {
        var unknown = new Answer(question.getId(), question.getPrompt(), null, Outcome.UNKNOWN);
        if (selection == null) return unknown;
        if (selection.isNull()) return new Answer(question.getId(), question.getPrompt(), null, Outcome.BLANK);
        var options = question.getOptions();
        if (!selection.isIntegralNumber() || !selection.canConvertToInt() || options == null
                || selection.intValue() < 0 || selection.intValue() >= options.size()) return unknown;
        var option = options.get(selection.intValue());
        if (option == null) return unknown;
        var key = question.getCorrectOptionId();
        boolean validKey = key != null && !key.isBlank()
                && options.stream().filter(Objects::nonNull).filter(item -> key.equals(item.getId())).count() == 1;
        var outcome = validKey ? (key.equals(option.getId()) ? Outcome.CORRECT : Outcome.INCORRECT) : Outcome.UNKNOWN;
        return new Answer(question.getId(), question.getPrompt(), option.getText(), outcome);
    }

    private ClassroomResponse ownedClass(Authentication auth, String classId) {
        return portal.ownedClass(classId, accounts.idByEmail(auth.getName()));
    }

    private ReportStudent enrollment(String classId, String enrollmentId) {
        return enrollments.findReportStudent(classId, enrollmentId).orElseThrow(ResourceNotFoundException::new);
    }

    private Quiz quiz(String classId, String quizId) {
        return quizzes.findByClassIdAndIdAndStatusNot(classId, quizId, QuizStatus.DRAFT)
                .orElseThrow(ResourceNotFoundException::new);
    }

    private static Student studentIdentity(ReportStudent student) {
        return new Student(student.getEnrollmentId(), student.getName(), student.getEmail());
    }

    private Map<String, QuizStatisticsRow> statistics(List<String> quizIds, List<String> userIds,
            Function<QuizStatisticsRow, String> key) {
        if (quizIds.isEmpty() || userIds.isEmpty()) return Map.of();
        return attempts.findStatistics(quizIds, userIds).stream().collect(Collectors.toMap(key, row -> row));
    }

    private static AssignmentProgress assignmentProgress(Assignment assignment, List<String> lessons,
            Map<String, Instant> completed, boolean archivedClass, Instant now) {
        int finished = (int) lessons.stream().filter(completed::containsKey).count();
        var reception = reception(assignment, archivedClass, now);
        var due = assignment.getDue();
        var cutoff = ClassroomDeadline.cutoff(due, assignment.getDueTime());
        return new AssignmentProgress(assignment.getId(), assignment.getTitle(), due, cutoff,
                reception, timing(finished < lessons.size(), reception, cutoff, now), finished, lessons.size());
    }

    private static QuizProgress quizProgress(Quiz quiz, QuizStatisticsRow stats, boolean archivedClass, Instant now) {
        var statistics = stats == null ? new QuizStatistics(0, null, null, null)
                : new QuizStatistics(stats.getSubmissions(), stats.getLatestScore(), stats.getBestScore(), stats.getLatestSubmittedAt());
        var reception = reception(quiz, archivedClass, now);
        var due = quiz.getDue();
        var cutoff = ClassroomDeadline.cutoff(due, quiz.getDueTime());
        return new QuizProgress(quiz.getId(), quiz.getTitle(), due, cutoff, reception,
                timing(stats == null, reception, cutoff, now),
                quiz.isRecipientScoped() || stats != null || applies(quiz, archivedClass), statistics);
    }

    private static PageRequest pageRequest(int page) {
        return pageRequest(page, PAGE_SIZE);
    }

    private static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(Math.clamp(page, 0, Integer.MAX_VALUE / size), size);
    }

    private static <T> ResultPage<T> resultPage(Page<T> page) {
        return new ResultPage<>(page.getContent(), page.getNumber(), page.getTotalPages(), page.getTotalElements());
    }
}
