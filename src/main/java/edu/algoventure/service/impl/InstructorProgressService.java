package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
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
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.EnrollmentRepository.ReportStudent;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningAttemptRepository.ClassroomPractice;
import edu.algoventure.repository.LearningAttemptRepository.PracticeAttemptRow;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizAttemptRepository.AttemptHeader;
import edu.algoventure.repository.QuizAttemptRepository.QuizStatisticsRow;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.QuizReceipt;
import edu.algoventure.service.ClassroomResults;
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
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static edu.algoventure.dto.response.InstructorProgressResponse.*;
import static edu.algoventure.service.impl.InstructorProgressRules.*;
import static edu.algoventure.service.impl.InstructorPracticeProgress.practiceCompletion;
import static edu.algoventure.service.impl.InstructorPracticeProgress.practiceLessonIds;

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
    private final QuizRepository quizzes;
    private final QuizAttemptRepository attempts;
    private final LearningAttemptRepository learningAttempts;
    private final LearningInteractionRepository learningInteractions;
    private final InstructorPracticeProgress practiceProgress;
    private final InstructorAttemptStatistics attemptStatistics;
    private final ClassroomResults gradebooks;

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
        var practiceMarks = practiceProgress.marks(List.of(student.getUserId()), assignmentIds);
        var book = gradebooks.load(classId, student.getUserId());
        var root = book.works().stream().filter(w -> w.parentId() == null && !w.canceled())
                .map(ClassroomResults.Work::id).collect(Collectors.toSet());
        var practice = new ArrayList<AssignmentProgress>();
        var assignmentItems = new LinkedHashMap<String, List<PracticeCompletion>>();
        for (var assignment : assigned) {
            var work = ClassroomResults.work(book, assignment.getId());
            var official = officialResult(book, assignment.getId(), student.getUserId());
            var completed = completionTimes(records.getOrDefault(assignment.getId(), List.of()));
            practice.add(assignmentProgress(assignment, archived, now, book, student.getUserId()));
            assignmentItems.put(assignment.getId(), deliveryLessons(assignment, work).stream()
                    .map(id -> practiceCompletion(student.getUserId(), work, official, id, completed.get(id), practiceMarks)).toList());
        }
        var classQuizzes = quizzes.findLearnerQuizzes(classId, student.getUserId(), true);
        var stats = statistics(classQuizzes.stream().map(Quiz::getId).toList(), List.of(student.getUserId()),
                QuizStatisticsRow::getQuizId);
        var counted = practice.stream().filter(p -> root.contains(p.id())).toList();
        var results = classQuizzes.stream().map(quiz -> quizProgress(quiz, quizScale(quiz),
                stats.getOrDefault(quiz.getId(), List.of()), archived, now, book, student.getUserId())).toList();
        int submitted = (int) results.stream().filter(q -> root.contains(q.id()) && q.completed()).count();
        var unverified = results.stream().filter(q -> !q.applicabilityKnown()).map(QuizProgress::id).toList();
        return new StudentReport(classroom.getName(), studentIdentity(student), book.quizAverage(), submitted,
                counted.stream().mapToInt(AssignmentProgress::completedItems).sum(),
                counted.stream().mapToInt(AssignmentProgress::assignedItems).sum(),
                (int) counted.stream().filter(assignment -> assignment.timing() == Timing.OVERDUE).count(),
                (int) results.stream().filter(q -> root.contains(q.id()) && q.timing() == Timing.OVERDUE).count(), practice, assignmentItems,
                results.stream().filter(quiz -> quiz.applicabilityKnown() || quiz.id().equals(quizId)).toList(),
                !unverified.isEmpty(), unverified);
    }

    public AssignmentDetail assignment(Authentication auth, String classId, String enrollmentId, String assignmentId) {
        var scope = studentAssignment(auth, classId, enrollmentId, assignmentId);
        var student = scope.student();
        var assignment = scope.assignment();
        var completed = completionTimes(completions.findAllByAssignmentIdInAndUserIdIn(
                List.of(assignmentId), List.of(student.getUserId())));
        var book = gradebooks.load(classId, student.getUserId());
        var work = ClassroomResults.work(book, assignmentId);
        var official = officialResult(book, assignmentId, student.getUserId());
        var lessonIds = deliveryLessons(assignment, work);
        var configurations = portal.deliveredLessonConfigs(assignment);
        var practiceMarks = practiceProgress.marks(List.of(student.getUserId()), List.of(assignmentId));
        var items = lessonIds.stream().map(id -> {
            var progress = practiceCompletion(student.getUserId(), work, official, id, completed.get(id), practiceMarks);
            var config = new LinkedHashMap<>(configurations.getOrDefault(id, Map.of()));
            if (config.get("stages") instanceof List<?> stages) {
                var selected = stages.stream().filter(raw -> raw instanceof Map<?,?> stage
                        && stage.get("stage") instanceof Number n && work.stages().get(id).contains(n.intValue())).toList();
                config.put("stages", selected);
                if (!selected.isEmpty()) {
                    var first = (Map<?,?>) selected.getFirst();
                    config.put("difficulty", edu.algoventure.enums.GameDifficulty.values()[((Number) first.get("stage")).intValue()-1].value());
                    config.put("timeLimitSeconds", first.get("timeLimitSeconds"));
                }
            } else if (id.startsWith("linked-")) {
                config.put("stages", work.stages().get(id).stream()
                        .map(n -> Map.of("stage", n, "timeLimitSeconds", Objects.requireNonNullElse(config.get("timeLimitSeconds"), 300)))
                        .toList());
            }
            return new PracticeItem(id, progress.completedAt(), config, progress.score(),
                    progress.status(), progress.latestAttemptAt(), progress.hasAttemptHistory(), progress.stages());
        }).toList();
        var practice = learningAttempts.findClassroomPractice(classId, assignmentId, student.getUserId());
        var evidence = lessonIds.stream().map(id -> practiceEvidence(id, practice))
                .filter(row -> row.minigameAttempts() > 0 || row.supplementaryAttempts() > 0).toList();
        return new AssignmentDetail(scope.classroom().getName(), studentIdentity(student),
                assignmentProgress(assignment, scope.classroom().getArchivedAt() != null, Instant.now(),
                        book, student.getUserId()),
                items, evidence);
    }

    private List<String> deliveryLessons(Assignment assignment, ClassroomResults.Work work) {
        // The template retains every lesson, including those outside a scoped makeup.
        return lessonIds(portal, assignment).stream().filter(work.stages()::containsKey).toList();
    }

    public PracticeStatistics practiceStatistics(Authentication auth, String classId, String assignmentId) {
        ownedClass(auth, classId);
        assignments.findReportAssignment(assignmentId, classId).orElseThrow(ResourceNotFoundException::new);
        var work = ClassroomResults.work(gradebooks.load(classId, null), assignmentId);
        return attemptStatistics.forAssignment(classId, work);
    }

    public ResultPage<AssignmentStudent> assignmentResults(Authentication auth, String classId, String assignmentId,
            int page, String query) {
        var classroom = ownedClass(auth, classId);
        var assignment = assignments.findReportAssignment(assignmentId, classId).orElseThrow(ResourceNotFoundException::new);
        var recipients = enrollments.findReportAssignmentRecipients(classId, assignmentId,
                query.strip().toLowerCase(Locale.ROOT), pageRequest(page));
        var book = gradebooks.load(classId, null);
        boolean makeup = ClassroomResults.work(book, assignmentId).parentId() != null;
        var now = Instant.now();
        boolean archivedClass = classroom.getArchivedAt() != null;
        return resultPage(recipients.map(student -> new AssignmentStudent(studentIdentity(student),
                assignmentProgress(assignment, archivedClass, now,
                        makeup ? gradebooks.load(classId, student.getUserId()) : book, student.getUserId()))));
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
        var work = ClassroomResults.work(gradebooks.load(classId, scope.student().getUserId()), assignmentId);
        if (!work.stages().containsKey(lessonId)) throw new ResourceNotFoundException();
        return scope;
    }

    private record StudentAssignmentScope(ClassroomResponse classroom, ReportStudent student, Assignment assignment) {
        private PracticeContext practiceContext(String lessonId) {
            return new PracticeContext(classroom.getName(), studentIdentity(student), assignment.getTitle(), lessonId);
        }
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
        var scale = quizScale(quiz);
        var now = Instant.now();
        var book = gradebooks.load(classId, null);
        boolean makeup = ClassroomResults.work(book, quizId).parentId() != null;
        return resultPage(members.map(student -> new QuizStudent(studentIdentity(student),
                quizProgress(quiz, scale, stats.getOrDefault(student.getUserId(), List.of()),
                        classroom.getArchivedAt() != null, now,
                        makeup ? gradebooks.load(classId, student.getUserId()) : book, student.getUserId()))));
    }

    public QuizHistory quizHistory(Authentication auth, String classId, String enrollmentId, String quizId, int page) {
        var classroom = ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var quiz = quiz(classId, quizId);
        if (!quiz.includesRecipient(student.getUserId())) throw new ResourceNotFoundException();
        var stats = statistics(List.of(quizId), List.of(student.getUserId()), QuizStatisticsRow::getQuizId);
        var scale = quizScale(quiz);
        var history = attempts.findAttemptHeaders(quizId, student.getUserId(), pageRequest(page))
                .map(row -> attemptHeader(row, attemptResult(quizId, row.getId(), row.getResult()), scale, null));
        return new QuizHistory(classroom.getName(), studentIdentity(student),
                quizProgress(quiz, scale, stats.getOrDefault(quizId, List.of()),
                        classroom.getArchivedAt() != null, Instant.now(), gradebooks.load(classId, student.getUserId()),
                        student.getUserId()), resultPage(history));
    }

    public AttemptDetail attempt(Authentication auth, String classId, String enrollmentId, String quizId, String attemptId) {
        ownedClass(auth, classId);
        var student = enrollment(classId, enrollmentId);
        var quiz = quiz(classId, quizId);
        if (!quiz.includesRecipient(student.getUserId())) throw new ResourceNotFoundException();
        var attempt = attempts.findByIdAndQuizIdAndUserId(attemptId, quizId, student.getUserId())
                .orElseThrow(ResourceNotFoundException::new);
        var scale = quizScale(quiz);
        var result = attemptResult(quizId, attemptId, attempt.getResult());
        var review = reviewAnswers(result, scale.questions());
        return new AttemptDetail(attemptHeader(attempt, result, scale, review), review.answers(), review.incomplete());
    }

    private Attempt attemptHeader(AttemptHeader attempt, JsonNode result, QuizScale scale, ReviewedAnswers review) {
        return new Attempt(attempt.getId(), attempt.getSubmittedAt(), recordedPercent(result, attempt.getScore()),
                earnedPoints(result, attempt.getScore(), scale, review), scale.maxPoints(), attempt.getDurationSeconds(),
                result.path("reason").asText(null));
    }

    // Do not regrade legacy answers. Only recover precision from explicitly recorded points.
    private static double recordedPercent(JsonNode result, int legacyScore) {
        var earned = integerValue(result.path("earnedPoints"));
        var max = integerValue(result.path("maxPoints"));
        return QuizReceipt.consistent(earned, max, legacyScore)
                ? 100.0 * earned / max : legacyScore;
    }

    public QuizQuestionReport quizQuestions(Authentication auth, String classId, String quizId) {
        ownedClass(auth, classId);
        var questions = questions(quiz(classId, quizId));
        var submitted = attempts.findClassAttempts(classId, quizId, UserRole.LEARNER.code());
        var counts = new LinkedHashMap<String, EnumMap<Outcome, Integer>>();
        var selections = new LinkedHashMap<String, Map<String, Integer>>();
        var reasons = new LinkedHashMap<String, Integer>();
        questions.forEach(question -> counts.putIfAbsent(question.getId(), new EnumMap<>(Outcome.class)));
        for (var attempt : submitted) {
            var result = attemptResult(quizId, attempt.getId(), attempt.getResult());
            reasons.merge(result.path("reason").asText("UNKNOWN"), 1, Integer::sum);
            for (var answer : reviewAnswers(result, questions).answers()) {
                var outcomes = counts.get(answer.questionId());
                if (outcomes != null) outcomes.merge(answer.outcome(), 1, Integer::sum);
                if (outcomes == null || answer.outcome() == Outcome.UNKNOWN) continue;
                var selected = selections.computeIfAbsent(answer.questionId(), key -> new LinkedHashMap<>());
                answer.selectedOptionIds().forEach(id -> selected.merge(id, 1, Integer::sum));
            }
        }
        var results = questions.stream().map(question -> {
            var outcomes = counts.get(question.getId());
            int incorrect = outcomes.getOrDefault(Outcome.INCORRECT, 0);
            int blank = outcomes.getOrDefault(Outcome.BLANK, 0);
            var selected = selections.getOrDefault(question.getId(), Map.of());
            var options = question.getOptions() == null ? List.<OptionStatistics>of()
                    : question.getOptions().stream().filter(Objects::nonNull)
                        .map(option -> new OptionStatistics(option.getId(), option.getText(),
                                question.getCorrectOptionIds().contains(option.getId()), selected.getOrDefault(option.getId(), 0)))
                        .toList();
            return new QuestionStatistics(question.getId(), question.getPrompt(),
                    incorrect + blank + outcomes.getOrDefault(Outcome.CORRECT, 0), incorrect, blank,
                    outcomes.getOrDefault(Outcome.UNKNOWN, 0), outcomes.getOrDefault(Outcome.CORRECT, 0), options);
        }).sorted(Comparator.comparingInt(QuestionStatistics::incorrect).reversed()).toList();
        int manual = reasons.getOrDefault("SUBMITTED", 0) + reasons.getOrDefault("ABANDONED", 0);
        int automatic = List.of("TIMEOUT", "DEADLINE", "DEVICE_CHANGED", "LEFT_CLASS").stream()
                .mapToInt(reason -> reasons.getOrDefault(reason, 0)).sum();
        var times = submitted.stream().map(AttemptHeader::getDurationSeconds).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).summaryStatistics();
        int submitters = (int) submitted.stream().map(AttemptHeader::getUserId).distinct().count();
        return new QuizQuestionReport(submitters, submitted.size(), results, manual, automatic, reasons,
                (int) times.getCount(), times.getSum(), times.getCount() > 0 ? times.getAverage() : null);
    }

    private List<QuizQuestionResponse> questions(Quiz quiz) {
        return portal.decode(quiz.getQuestions(), new TypeReference<List<QuizQuestionResponse>>() {});
    }

    private record QuizScale(List<QuizQuestionResponse> questions, Integer maxPoints) {}

    private QuizScale quizScale(Quiz quiz) {
        List<QuizQuestionResponse> snapshot;
        try {
            snapshot = questions(quiz);
        } catch (IllegalStateException invalidLegacyQuiz) {
            return new QuizScale(List.of(), null);
        }
        if (snapshot == null || snapshot.stream().anyMatch(Objects::isNull)) return new QuizScale(List.of(), null);
        long points = snapshot.stream().mapToLong(QuizQuestionResponse::getPoints).sum();
        var maxPoints = points > 0 && points <= Integer.MAX_VALUE
                && snapshot.stream().allMatch(question -> question.getPoints() > 0) ? (int) points : null;
        return new QuizScale(snapshot, maxPoints);
    }

    private record ReviewedAnswers(List<Answer> answers, boolean incomplete) {}

    private JsonNode attemptResult(String quizId, String attemptId, String storedResult) {
        try {
            var result = portal.decode(storedResult, JsonNode.class);
            if (result != null && result.isObject()
                    && (!result.hasNonNull("assignmentId") || quizId.equals(result.path("assignmentId").asText()))
                    && (!result.hasNonNull("id") || attemptId.equals(result.path("id").asText()))) return result;
        } catch (IllegalStateException invalidLegacyResult) {
            return MissingNode.getInstance();
        }
        return MissingNode.getInstance();
    }

    private ReviewedAnswers reviewAnswers(JsonNode result, List<QuizQuestionResponse> questions) {
        var saved = new LinkedHashMap<String, JsonNode>();
        boolean usable = result.path("answers").isArray();
        if (usable) {
            for (JsonNode answer : result.path("answers")) {
                if (!answer.path("questionId").isTextual() || answer.path("questionId").asText().isBlank()) continue;
                String id = answer.path("questionId").asText();
                var selection = answer.hasNonNull("selectedOptionIds") ? answer.get("selectedOptionIds")
                        : answer.get("selectedIndex");
                saved.put(id, saved.containsKey(id) ? null : selection);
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
        return new ReviewedAnswers(answers, incomplete);
    }

    private Integer earnedPoints(String quizId, String attemptId, String result, int score, QuizScale scale) {
        if (scale.maxPoints() == null) return null;
        return earnedPoints(attemptResult(quizId, attemptId, result), score, scale, null);
    }

    private Integer earnedPoints(JsonNode result, int score, QuizScale scale, ReviewedAnswers review) {
        if (scale.maxPoints() == null) return null;
        int total = scale.maxPoints();
        var savedPoints = integerValue(result.path("earnedPoints"));
        if (Objects.equals(integerValue(result.path("maxPoints")), total)
                && QuizReceipt.consistent(savedPoints, total, score))
            return savedPoints;

        var answers = review != null ? review : reviewAnswers(result, scale.questions());
        if (answers.incomplete()) return uniqueLegacyPoints(score, scale);
        int earned = 0;
        for (int index = 0; index < scale.questions().size(); index++) {
            if (answers.answers().get(index).outcome() == Outcome.CORRECT) earned += scale.questions().get(index).getPoints();
        }
        return Math.round(earned * 100.0 / total) == score ? earned : null;
    }

    private static Integer uniqueLegacyPoints(int score, QuizScale scale) {
        if (score < 0 || score > 100) return null;
        int total = scale.maxPoints();
        // Invert the half-open rounding interval before checking the quiz's available point values.
        long first = Math.max(0, Math.ceilDiv((2L * score - 1) * total, 200));
        long last = Math.min(total, Math.ceilDiv((2L * score + 1) * total, 200) - 1);
        if (first != last) return null;

        int target = (int) Math.min(first, total - first);
        if (target == 0) return (int) first;
        boolean[] reachable = new boolean[target + 1];
        reachable[0] = true;
        for (var question : scale.questions()) {
            int points = question.getPoints();
            for (int value = target; value >= points; value--) reachable[value] |= reachable[value - points];
        }
        return reachable[target] ? (int) first : null;
    }

    private Integer bestPoints(List<QuizStatisticsRow> bestAttempts, QuizScale scale) {
        // Different point totals can round to the same best percentage.
        int best = 0;
        boolean incomplete = false;
        for (var attempt : bestAttempts) {
            var earned = earnedPoints(attempt.getQuizId(), attempt.getAttemptId(), attempt.getResult(), attempt.getBestScore(), scale);
            if (earned == null) incomplete = true;
            else if (earned.equals(scale.maxPoints())) return earned;
            else best = Math.max(best, earned);
        }
        return incomplete ? null : best;
    }

    private Answer answer(QuizQuestionResponse question, JsonNode selection) {
        var unknown = new Answer(question.getId(), question.getPrompt(), null, Outcome.UNKNOWN);
        if (selection == null) return unknown;
        if (selection.isNull() || selection.isArray() && selection.isEmpty())
            return new Answer(question.getId(), question.getPrompt(), null, Outcome.BLANK);
        var options = question.getOptions();
        if (options == null || options.stream().anyMatch(option ->
                option == null || option.getId() == null || option.getText() == null)) return unknown;
        var ids = new LinkedHashSet<String>();
        if (selection.isArray()) {
            for (var id : selection)
                if (!id.isTextual() || !ids.add(id.textValue())) return unknown;
        } else if (selection.isIntegralNumber() && selection.canConvertToInt()
                && selection.intValue() >= 0 && selection.intValue() < options.size()) {
            ids.add(options.get(selection.intValue()).getId());
        } else return unknown;
        var choices = options.stream().filter(option -> ids.contains(option.getId())).toList();
        var key = Set.copyOf(question.getCorrectOptionIds());
        if (choices.size() != ids.size() || key.isEmpty()
                || !options.stream().map(option -> option.getId()).toList().containsAll(key)) return unknown;
        var texts = choices.stream().map(option -> option.getText()).toList();
        return new Answer(question.getId(), question.getPrompt(), String.join(", ", texts),
                key.equals(ids) ? Outcome.CORRECT : Outcome.INCORRECT,
                choices.stream().map(option -> option.getId()).toList(), texts);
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
        return new Student(student.getEnrollmentId(), student.getUserId(), student.getName(), student.getEmail());
    }

    private Map<String, List<QuizStatisticsRow>> statistics(List<String> quizIds, List<String> userIds,
            Function<QuizStatisticsRow, String> key) {
        if (quizIds.isEmpty() || userIds.isEmpty()) return Map.of();
        return attempts.findStatistics(quizIds, userIds).stream().collect(Collectors.groupingBy(key));
    }

    private static ClassroomResults.Result officialResult(ClassroomResults.Gradebook book, String workId, String userId) {
        return book.students().stream().filter(s -> s.userId().equals(userId))
                .flatMap(s -> s.results().stream()).filter(r -> r.id().equals(workId)).findFirst()
                .orElseThrow(ResourceNotFoundException::new);
    }

    private static AssignmentProgress assignmentProgress(Assignment assignment, boolean archivedClass, Instant now,
            ClassroomResults.Gradebook book, String userId) {
        var work = ClassroomResults.work(book, assignment.getId());
        var official = officialResult(book, work.id(), userId);
        int finished = (int) work.stages().entrySet().stream()
                .filter(s -> official.passed().getOrDefault(s.getKey(), List.of()).containsAll(s.getValue())).count();
        var cutoff = official.dueAt();
        var reception = archivedClass || assignment.getArchivedAt() != null ? Reception.ARCHIVED
                : !work.open() ? Reception.CLOSED
                : cutoff != null && !now.isBefore(cutoff) ? Reception.EXPIRED : Reception.OPEN;
        int passed = official.passed().values().stream().mapToInt(List::size).sum();
        int total = work.stages().values().stream().mapToInt(List::size).sum();
        return new AssignmentProgress(work.id(), work.title(), assignment.getDue(), cutoff, official.preciseDeadline(),
                reception, timing(official, reception, now), finished, work.stages().size(),
                official.score(), official.completed(), official.reason(), work.canceled(), official.submittedAt(),
                official.incidentStatus(), official.missingScore(), passed, total, official.replacement(),
                official.creditedMakeupId(), official.creditedMakeupDueAt(), official.verifyingMakeupId(), official.canPlay());
    }

    private QuizProgress quizProgress(Quiz quiz, QuizScale scale, List<QuizStatisticsRow> bestAttempts,
            boolean archivedClass, Instant now, ClassroomResults.Gradebook book, String userId) {
        var work = ClassroomResults.work(book, quiz.getId());
        var official = officialResult(book, work.id(), userId);
        var stats = bestAttempts.isEmpty() ? null : bestAttempts.getFirst();
        // The deadline may already have been reached while the receipt worker is still running.
        // Display the official timestamp without inventing a persisted receipt or attempt id.
        // A closed original can include a later makeup in its combined grade. Its
        // attempt history must still show the time of this delivery's last receipt.
        Instant latest = work.open() ? official.submittedAt() : null;
        if (stats != null && stats.getLatestSubmittedAt() != null
                && (latest == null || stats.getLatestSubmittedAt().isAfter(latest))) latest = stats.getLatestSubmittedAt();
        var statistics = stats == null ? new QuizStatistics(0, null, null, latest, null)
                : new QuizStatistics(stats.getSubmissions(),
                        recordedPercent(attemptResult(quiz.getId(), stats.getLatestId(), stats.getLatestResult()),
                                stats.getLatestScore()),
                        bestAttempts.stream().mapToDouble(row -> recordedPercent(
                                attemptResult(quiz.getId(), row.getAttemptId(), row.getResult()), row.getBestScore()))
                                .max().orElseThrow(),
                        latest, bestPoints(bestAttempts, scale));
        var cutoff = official.dueAt();
        var reception = archivedClass || quiz.getArchivedAt() != null ? Reception.ARCHIVED
                : !work.open() ? Reception.CLOSED
                : cutoff != null && !now.isBefore(cutoff) ? Reception.EXPIRED : Reception.OPEN;
        return new QuizProgress(quiz.getId(), quiz.getTitle(), quiz.getDue(), cutoff, official.preciseDeadline(), reception,
                timing(official, reception, now),
                quiz.isRecipientScoped() || stats != null || applies(quiz, archivedClass), statistics, scale.maxPoints(),
                official.score(), official.completed(), official.reason(), work.canceled(), official.submittedAt(),
                official.incidentStatus(), official.missingScore(), official.quizOutcome(),
                official.creditedMakeupId(), official.creditedMakeupDueAt(), official.replacement(),
                official.verifyingMakeupId(), official.canPlay());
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
