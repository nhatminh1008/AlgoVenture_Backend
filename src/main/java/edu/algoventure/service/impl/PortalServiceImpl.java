package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.StudentProgressResponse;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Account;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.AssignmentCompletion;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizMaterial;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AssignmentCompletionRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizMaterialRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.PortalService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PortalServiceImpl implements PortalService {
  private final ClassroomRepository classrooms;
  private final AssignmentRepository assignments;
  private final QuizRepository quizzes;
  private final QuizMaterialRepository quizMaterials;
  private final EnrollmentRepository enrollments;
  private final AccountRepository accounts;
  private final QuizAttemptRepository quizAttempts;
  private final AssignmentCompletionRepository assignmentCompletions;
  private final ObjectMapper json;
  private final CatalogService catalog;

  public PortalServiceImpl(ClassroomRepository classrooms, AssignmentRepository assignments,
      QuizRepository quizzes, QuizMaterialRepository quizMaterials, EnrollmentRepository enrollments,
      AccountRepository accounts, QuizAttemptRepository quizAttempts,
      AssignmentCompletionRepository assignmentCompletions, ObjectMapper json, CatalogService catalog) {
    this.classrooms = classrooms;
    this.assignments = assignments;
    this.quizzes = quizzes;
    this.quizMaterials = quizMaterials;
    this.enrollments = enrollments;
    this.accounts = accounts;
    this.quizAttempts = quizAttempts;
    this.assignmentCompletions = assignmentCompletions;
    this.json = json;
    this.catalog = catalog;
  }

  @Override public CatalogService catalog() { return catalog; }
  @Override public String id() { return UUID.randomUUID().toString(); }
  @Override public String encode(Object value) { try { return json.writeValueAsString(value); } catch (Exception exception) { throw new IllegalStateException(exception); } }
  @Override public Object decode(String value) { try { return json.readValue(value, Object.class); } catch (Exception exception) { throw new IllegalStateException(exception); } }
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

  @Override public Map<String, Object> map(Object... pairs) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int index = 0; index < pairs.length; index += 2) result.put((String) pairs[index], pairs[index + 1]);
    return result;
  }
  @Override public ClassroomResponse classroom(Classroom value) {
    return new ClassroomResponse(value.getId(), value.getInviteCode(), value.getInstructorId(), value.getName(),
        value.getDescription(), value.getTopicId(), value.getLevel().value(), value.getCreatedAt().toInstant().toString());
  }
  @Override public ClassroomResponse ownedClass(String classId, String owner) {
    return classroom(classrooms.findByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new));
  }
  @Override public AssignmentResponse assignment(Assignment value) {
    return new AssignmentResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
        value.getStatus().value(), Objects.toString(value.getDue(), ""), decode(value.getLessonIds(), new TypeReference<>() {}),
        decode(value.getLessonConfigs(), new TypeReference<>() {}));
  }
  @Override
  public QuizResponse quiz(Quiz value) {
    return quiz(value, quizMaterials.findAllByQuizId(value.getId()).stream()
        .map(QuizMaterial::getMaterialId).toList());
  }

  @Override
  public List<QuizResponse> quizResponses(List<Quiz> values) {
    if (values.isEmpty()) return List.of();
    var links = quizMaterials.findAllByQuizIdIn(values.stream().map(Quiz::getId).toList()).stream()
        .collect(Collectors.groupingBy(QuizMaterial::getQuizId,
            Collectors.mapping(QuizMaterial::getMaterialId, Collectors.toList())));
    return values.stream().map(quiz -> quiz(quiz, links.getOrDefault(quiz.getId(), List.of()))).toList();
  }

  private QuizResponse quiz(Quiz value, List<String> materialIds) {
    return new QuizResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
        value.getStatus().value(), Objects.toString(value.getDue(), ""), decode(value.getQuestions(), new TypeReference<>() {}),
        value.getCreatedAt().toInstant().toString(), value.getUpdatedAt().toInstant().toString(), materialIds);
  }

  @Override
  public InstructorStateResponse state(String owner) {
    List<Classroom> owned = classrooms.findAllByInstructorIdOrderByCreatedAt(owner);
    List<String> classIds = owned.stream().map(Classroom::getId).toList();
    if (classIds.isEmpty()) return new InstructorStateResponse(List.of(), List.of(), List.of(), List.of());
    var assigned = assignments.findAllByClassIdInOrderByTitle(classIds);
    var enrolled = enrollments.findAllByClassIdIn(classIds);
    var userIds = enrolled.stream().map(Enrollment::getUserId).distinct().toList();
    var accountById = accounts.findAllById(userIds).stream().collect(Collectors.toMap(Account::getId, account -> account));
    var activeByClass = assigned.stream().filter(assignment -> assignment.getStatus() == AssignmentStatus.ACTIVE)
        .collect(Collectors.groupingBy(Assignment::getClassId));
    var scores = quizAttempts.findBestScores(classIds, userIds).stream()
        .collect(Collectors.groupingBy(score -> new StudentClass(score.getUserId(), score.getClassId()),
            Collectors.mapping(QuizAttemptRepository.BestScore::getScore, Collectors.toList())));
    var activeIds = activeByClass.values().stream().flatMap(List::stream).map(Assignment::getId).toList();
    var completions = assignmentCompletions.findAllByAssignmentIdInAndUserIdIn(activeIds, userIds).stream()
        .collect(Collectors.groupingBy(AssignmentCompletion::getUserId));
    var students = enrolled.stream().sorted(Comparator.comparing(row -> accountById.get(row.getUserId()).getName()))
        .map(row -> {
          var account = accountById.get(row.getUserId());
          return studentResponse(row.getId(), row.getClassId(), account.getName(), account.getEmail(),
              scores.getOrDefault(new StudentClass(row.getUserId(), row.getClassId()), List.of()),
              activeByClass.getOrDefault(row.getClassId(), List.of()), completions.getOrDefault(row.getUserId(), List.of()));
        }).toList();
    return new InstructorStateResponse(owned.stream().map(this::classroom).toList(),
        assigned.stream().map(this::assignment).toList(), quizResponses(quizzes.findAllByClassIdInOrderByCreatedAt(classIds)), students);
  }

  @Value
  private static class StudentClass {
    String userId;
    String classId;
  }

  @Override
  public StudentProgressResponse student(String enrollmentId, String userId, String classId, String name, String email) {
    var assigned = assignments.findAllByClassIdAndStatus(classId, AssignmentStatus.ACTIVE);
    var scores = quizAttempts.findBestScores(List.of(classId), List.of(userId)).stream()
        .map(QuizAttemptRepository.BestScore::getScore).toList();
    var completions = assignmentCompletions.findAllByAssignmentIdInAndUserId(
        assigned.stream().map(Assignment::getId).toList(), userId);
    return studentResponse(enrollmentId, classId, name, email, scores, assigned, completions);
  }

  private StudentProgressResponse studentResponse(String enrollmentId, String classId, String name, String email,
      List<Integer> scores, List<Assignment> assigned, List<AssignmentCompletion> completions) {
    var completedByAssignment = completions.stream().collect(Collectors.groupingBy(AssignmentCompletion::getAssignmentId));
    int required = 0;
    int finished = 0;
    for (Assignment assignment : assigned) {
      List<?> lessonIds = (List<?>) decode(assignment.getLessonIds());
      required += lessonIds.size();
      finished += completedByAssignment.getOrDefault(assignment.getId(), List.of()).stream()
          .map(AssignmentCompletion::getLessonId).filter(lessonIds::contains).count();
    }
    var average = scores.stream().mapToInt(Integer::intValue).average();
    return new StudentProgressResponse(enrollmentId, classId, name, email,
        average.isPresent() ? Math.round(average.getAsDouble()) : null, scores.size(), finished, required,
        required == 0 ? null : Math.round(finished * 100.0 / required));
  }

  @Override public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId) {
    Assignment assignment = assignments.findById(assignmentId).orElseThrow(ResourceNotFoundException::new);
    if (!enrollments.existsByClassIdAndUserId(assignment.getClassId(), userId) || assignment.getStatus() != AssignmentStatus.ACTIVE) throw new ResourceNotFoundException();
    AssignmentResponse value = assignment(assignment);
    if (!value.getLessonIds().contains(lessonId)) throw new ResourceNotFoundException();
    String due = value.getDue();
    if (!due.isEmpty() && LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).isAfter(LocalDate.parse(due))) throw ApplicationException.validationFailed("Bài giao đã quá hạn.");
    return value;
  }
}
