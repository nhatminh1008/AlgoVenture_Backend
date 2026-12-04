package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.StudentProgressResponse;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Account;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.Quiz;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.impl.InstructorPracticeProgress.PracticeMarks;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.time.OffsetDateTime;

import lombok.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static edu.algoventure.dto.response.InstructorProgressResponse.Reception;
import static edu.algoventure.dto.response.InstructorProgressResponse.PracticeStatus;
import static edu.algoventure.service.impl.InstructorPracticeProgress.practiceCompletion;
import static edu.algoventure.service.impl.InstructorProgressRules.*;

@Service
@Transactional
public class PortalServiceImpl implements PortalService {
  private final ClassroomRepository classrooms;
  private final AssignmentRepository assignments;
  private final QuizRepository quizzes;
  private final EnrollmentRepository enrollments;
  private final AccountRepository accounts;
  private final QuizAttemptRepository quizAttempts;
  private final CompletionRecordRepository assignmentCompletions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final GameChallengeRepository gameChallenges;
  private final ObjectMapper json;
  private final CatalogService catalog;
  private final InstructorPracticeProgress practiceProgress;

  public PortalServiceImpl(ClassroomRepository classrooms, AssignmentRepository assignments,
      QuizRepository quizzes, EnrollmentRepository enrollments,
      AccountRepository accounts, QuizAttemptRepository quizAttempts,
      CompletionRecordRepository assignmentCompletions, AcceptedAttemptRepository acceptedAttempts,
      GameChallengeRepository gameChallenges, ObjectMapper json, CatalogService catalog,
      InstructorPracticeProgress practiceProgress) {
    this.classrooms = classrooms;
    this.assignments = assignments;
    this.quizzes = quizzes;
    this.enrollments = enrollments;
    this.accounts = accounts;
    this.quizAttempts = quizAttempts;
    this.assignmentCompletions = assignmentCompletions;
    this.acceptedAttempts = acceptedAttempts;
    this.gameChallenges = gameChallenges;
    this.json = json;
    this.catalog = catalog;
    this.practiceProgress = practiceProgress;
  }

    @Override
    public CatalogService catalog() {
        return catalog;
    }

    @Override
    public String id() {
        return UUID.randomUUID().toString();
    }

    @Override
    public String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Override
    public Object decode(String value) {
        try {
            return json.readValue(value, Object.class);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

  @Override
  public <T> T decode(String value, TypeReference<T> type) {
    try {
      return json.readValue(value, type);
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  @Override
  public <T> T decode(String value, Class<T> type) {
    try {
      return json.readValue(value, type);
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

    @Override
    public Map<String, Object> map(Object... pairs) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int index = 0; index < pairs.length; index += 2) result.put((String) pairs[index], pairs[index + 1]);
    return result;
  }

    @Override
    public ClassroomResponse classroom(Classroom value) {
    return new ClassroomResponse(value.getId(), value.getInstructorId(), value.getName(),
        value.getDescription(), value.getLevel().value(),
        value.getCreatedAt().toInstant().toString(), archiveTime(value.getArchivedAt()));
  }

    @Override
    public ClassroomResponse ownedClass(String classId, String owner) {
    return classroom(classrooms.findByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new));
  }

    private static String archiveTime(OffsetDateTime value) {
    return value == null ? null : value.toInstant().toString();
  }

  @Override
  public Classroom activeClassForWrite(String classId) {
    return requireActive(classrooms.lockForUse(classId).orElseThrow(ResourceNotFoundException::new));
  }

  @Override
  public Classroom activeOwnedClassForWrite(String classId, String owner) {
    return requireActive(ownedClassForWrite(classId, owner));
  }

  @Override
  public Classroom ownedClassForWrite(String classId, String owner) {
    return requireOwner(classrooms.lockForUse(classId).orElseThrow(ResourceNotFoundException::new), owner);
  }

  @Override
  public Classroom lockOwnedClassForDelivery(String classId, String owner) {
    return classrooms.findFirstByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new);
  }

  @Override
  public Classroom ownedAssignmentClassForWrite(String assignmentId, String owner) {
    return requireOwner(classrooms.lockForAssignment(assignmentId).orElseThrow(ResourceNotFoundException::new), owner);
  }

  @Override
  public Classroom ownedQuizClassForWrite(String quizId, String owner) {
    return requireOwner(classrooms.lockForQuiz(quizId).orElseThrow(ResourceNotFoundException::new), owner);
  }

  private Classroom requireOwner(Classroom classroom, String owner) {
    if (!owner.equals(classroom.getInstructorId())) throw new ResourceNotFoundException();
    return classroom;
  }

  private Classroom requireActive(Classroom classroom) {
    if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    return classroom;
  }

    @Override
    public AssignmentResponse assignment(Assignment value) {
    return new AssignmentResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
        value.getStatus().value(), Objects.toString(value.getDue(), ""), value.getDueTime(), value.getMaxAttempts(), value.isAllowRetake(),
        decode(value.getLessonIds(), new TypeReference<>() {}),
        decode(value.getLessonConfigs(), new TypeReference<>() {}), archiveTime(value.getArchivedAt()),
        value.getAssignmentTemplate().getId(), value.getRecipientUserIds().size());
  }

  @Override
  public QuizResponse quiz(Quiz value) {
    return new QuizResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
                value.getStatus().value(), Objects.toString(value.getDue(), ""), value.getDueTime(), value.getMaxAttempts(), value.isAllowRetake(),
                value.isRecipientScoped() ? value.getRecipientUserIds().size() : null,
                decode(value.getQuestions(), new TypeReference<>() {
        }),
        value.getCreatedAt().toInstant().toString(), value.getUpdatedAt().toInstant().toString(), archiveTime(value.getArchivedAt()));
  }

  @Override
  public List<QuizResponse> quizResponses(List<Quiz> values) {
    return values.stream().map(this::quiz).toList();
  }

  @Override
  public InstructorStateResponse state(String owner) {
    List<Classroom> owned = classrooms.findAllByInstructorIdOrderByCreatedAt(owner);
    List<String> classIds = owned.stream().map(Classroom::getId).toList();
    if (classIds.isEmpty()) return new InstructorStateResponse(List.of(), List.of(), List.of(), List.of());
    var assigned = assignments.findClassAssignments(classIds);
    var enrolled = enrollments.findLearnerEnrollmentsByClassIdIn(classIds);
    var userIds = enrolled.stream().map(Enrollment::getUserId).distinct().toList();
    var accountById = accounts.findAllById(userIds).stream().collect(Collectors.toMap(Account::getId, account -> account));
    var now = Instant.now();
    var archivedClasses = owned.stream().filter(row -> row.getArchivedAt() != null)
        .map(Classroom::getId).collect(Collectors.toSet());
    var quizRows = quizzes.findAllByClassIdInOrderByCreatedAt(classIds);
    var datedQuizzesByClass = quizRows.stream()
        .filter(quiz -> quiz.getDue() != null && applies(quiz, archivedClasses.contains(quiz.getClassId())))
        .collect(Collectors.groupingBy(Quiz::getClassId));
    var scores = (userIds.isEmpty() ? List.<QuizAttemptRepository.BestScore>of()
        : quizAttempts.findBestScores(classIds, userIds)).stream()
        .collect(Collectors.groupingBy(score -> new StudentClass(score.getUserId(), score.getClassId())));
    var delivered = assigned.stream().filter(assignment -> assignment.getStatus() != AssignmentStatus.DRAFT).toList();
    var byRecipient = new HashMap<StudentClass, List<Assignment>>();
    var assignedLessons = new HashMap<String, List<String>>();
    for (var assignment : delivered) {
      assignedLessons.put(assignment.getId(), lessonIds(this, assignment));
      for (String recipient : assignment.getRecipientUserIds()) {
        byRecipient.computeIfAbsent(new StudentClass(recipient, assignment.getClassId()), key -> new ArrayList<>())
            .add(assignment);
      }
    }
    var completed = (delivered.isEmpty() || userIds.isEmpty() ? List.<CompletionRecord>of()
        : assignmentCompletions.findAllByAssignmentIdInAndUserIdIn(delivered.stream().map(Assignment::getId).toList(), userIds))
        .stream().collect(Collectors.groupingBy(CompletionRecord::getUserId, Collectors.collectingAndThen(
            Collectors.toList(), PortalServiceImpl::completedLessonIds)));
    var practiceMarks = practiceProgress.marks(userIds, delivered.stream()
        .filter(assignment -> reception(assignment, archivedClasses.contains(assignment.getClassId()), now) == Reception.EXPIRED)
        .map(Assignment::getId).toList());
    var students = enrolled.stream().sorted(Comparator.comparing((Enrollment row) -> accountById.get(row.getUserId()).getName())
            .thenComparing(Enrollment::getId))
        .map(row -> {
          var account = accountById.get(row.getUserId());
          var key = new StudentClass(row.getUserId(), row.getClassId());
          return studentResponse(row.getId(), row.getUserId(), row.getClassId(), account.getName(), account.getEmail(),
              scores.getOrDefault(key, List.of()), byRecipient.getOrDefault(key, List.of()), assignedLessons,
              completed.getOrDefault(row.getUserId(), Map.of()), datedQuizzesByClass.getOrDefault(row.getClassId(), List.of()),
              archivedClasses.contains(row.getClassId()), now, practiceMarks);
        }).toList();
    return new InstructorStateResponse(owned.stream().map(this::classroom).toList(),
        assigned.stream().filter(assignment -> assignment.getStatus() != AssignmentStatus.DRAFT || assignment.getArchivedAt() == null)
            .map(this::assignment).toList(),
        quizResponses(quizRows.stream()
            .filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT || quiz.getArchivedAt() == null)
            .toList()), students);
  }

  @Value
  private static class StudentClass {
    String userId;
    String classId;
  }

  @Override
  public StudentProgressResponse student(String enrollmentId, String userId, String classId, String name, String email) {
    var now = Instant.now();
    boolean archived = classrooms.findById(classId).orElseThrow(ResourceNotFoundException::new).getArchivedAt() != null;
    var assigned = assignments.findStudentAssignments(classId, userId, false);
    var lessons = assigned.stream().collect(Collectors.toMap(Assignment::getId, assignment -> lessonIds(this, assignment)));
    var completions = lessons.isEmpty() ? List.<CompletionRecord>of()
        : assignmentCompletions.findAllByAssignmentIdInAndUserIdIn(List.copyOf(lessons.keySet()), List.of(userId));
    var datedQuizzes = quizzes.findAllByClassIdInOrderByCreatedAt(List.of(classId)).stream()
        .filter(quiz -> quiz.getDue() != null && applies(quiz, archived)).toList();
    var practiceMarks = practiceProgress.marks(List.of(userId), assigned.stream()
        .filter(assignment -> reception(assignment, archived, now) == Reception.EXPIRED)
        .map(Assignment::getId).toList());
    return studentResponse(enrollmentId, userId, classId, name, email,
        quizAttempts.findBestScores(List.of(classId), List.of(userId)), assigned, lessons,
        completedLessonIds(completions), datedQuizzes, archived, now, practiceMarks);
  }

  private static Map<String, Set<String>> completedLessonIds(List<CompletionRecord> completions) {
    return completions.stream().filter(row -> completedAt(row) != null)
        .collect(Collectors.groupingBy(CompletionRecord::getAssignmentId,
            Collectors.mapping(CompletionRecord::getLessonId, Collectors.toSet())));
  }

  private StudentProgressResponse studentResponse(String enrollmentId, String userId, String classId,
      String name, String email, List<QuizAttemptRepository.BestScore> scores, List<Assignment> assigned,
      Map<String, List<String>> lessonIds, Map<String, Set<String>> completedIds,
      List<Quiz> datedQuizzes, boolean archived, Instant now, PracticeMarks practiceMarks) {
    int required = 0, finished = 0, overdueAssignments = 0, overduePracticeItems = 0;
    LocalDate nextDue = null;
    for (var assignment : assigned) {
      var lessons = lessonIds.get(assignment.getId());
      var completed = completedIds.getOrDefault(assignment.getId(), Set.of());
      int finishedInAssignment = (int) lessons.stream().filter(completed::contains).count();
      required += lessons.size();
      finished += finishedInAssignment;
      if (finishedInAssignment == lessons.size()) continue;
      var reception = reception(assignment, archived, now);
      if (reception == Reception.EXPIRED) {
        overdueAssignments++;
        overduePracticeItems += (int) lessons.stream().filter(lesson -> !completed.contains(lesson))
            .filter(lesson -> practiceCompletion(userId, assignment.getId(), lesson, null, practiceMarks)
                .status() != PracticeStatus.TIMED_OUT)
            .count();
      }
      var due = assignment.getDue();
      if (reception == Reception.OPEN && due != null && (nextDue == null || due.isBefore(nextDue))) nextDue = due;
    }
    int quizOverdue = 0;
    var submitted = scores.stream().map(QuizAttemptRepository.BestScore::getQuizId).collect(Collectors.toSet());
    for (var quiz : datedQuizzes) {
      if (!quiz.includesRecipient(userId) || submitted.contains(quiz.getId())) continue;
      var due = quiz.getDue();
      if (ClassroomDeadline.expired(due, quiz.getDueTime(), now)) quizOverdue++;
      else if (nextDue == null || due.isBefore(nextDue)) nextDue = due;
    }
    return new StudentProgressResponse(enrollmentId, classId, name, email,
        averageBest(scores.stream().map(QuizAttemptRepository.BestScore::getScore).toList()), scores.size(),
        finished, required, required == 0 ? null : Math.round(finished * 100.0 / required),
        userId, overdueAssignments, quizOverdue, nextDue, overduePracticeItems);
  }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId) {
    return learnerAssignment(userId, assignmentId, lessonId, true);
  }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId, boolean requireOpen) {
    // Acquire the classroom before its assignment or quiz.
    Classroom classroom = classrooms.lockForAssignment(assignmentId, userId).orElseThrow(ResourceNotFoundException::new);
    Assignment assignment = assignments.lockForSubmission(assignmentId, userId)
        .filter(row -> row.getStatus() != AssignmentStatus.DRAFT).orElseThrow(ResourceNotFoundException::new);
    AssignmentResponse value = assignment(assignment);
    if (value.getLessonIds().stream().flatMap(lesson -> CatalogService.currentLessons(lesson).stream()).noneMatch(lessonId::equals))
      throw new ResourceNotFoundException();
    if (!requireOpen) return value;
    requireActive(classroom);
    if (assignment.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
    if (assignment.getStatus() == AssignmentStatus.CLOSED)
      throw ApplicationException.resourceConflict("Bài giao đã đóng.");
        if (ClassroomDeadline.expired(assignment.getDue(), assignment.getDueTime(), Instant.now()))
            throw ApplicationException.validationFailed("Bài giao đã quá hạn.");
    return value;
  }

  @Override
  public AssignmentResponse learnerAssignmentForAttempt(String userId, String assignmentId, String lessonId, int stage) {
    // Serialize issuance until the challenge is saved, in the same lock order as completion.
    accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
    var assignment = learnerAssignment(userId, assignmentId, lessonId);
    requireAssignmentAttemptUncompleted(assignment, userId, lessonId, stage);
    // Linked-list lessons issue one challenge for each required stage.
    boolean issued = lessonId.startsWith("linked-")
        ? gameChallenges.existsByAssignmentIdAndUserIdAndLessonIdAndDifficulty(assignmentId, userId, lessonId,
            switch (stage) { case 1 -> "easy"; case 2 -> "medium"; default -> "hard"; })
        : gameChallenges.existsByAssignmentIdAndUserIdAndLessonId(assignmentId, userId, lessonId);
    if (issued) throw ApplicationException.resourceConflict("No attempts remaining for this challenge.");
    return assignment;
  }

  @Override
  public void requireAssignmentAttemptUncompleted(AssignmentResponse assignment, String userId, String lessonId, int stage) {
    if (acceptedAttempts.existsByAssignmentIdAndUserIdAndLessonIdAndStageAndReceiptRecordedTrue(
            assignment.getId(), userId, lessonId, stage)
        || assignment.getLessonIds().stream().filter(id -> CatalogService.currentLessons(id).contains(lessonId))
            .anyMatch(id -> assignmentCompletions.findByAssignmentIdAndUserIdAndLessonId(assignment.getId(), userId, id)
                .filter(CompletionRecord::isAwardRecorded).isPresent()))
      throw ApplicationException.resourceConflict("This challenge has already been completed.");
  }
}
