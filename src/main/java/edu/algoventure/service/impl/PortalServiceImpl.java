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
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizMaterial;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.CompletionRecordRepository;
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
import java.time.OffsetDateTime;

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
    private final CompletionRecordRepository assignmentCompletions;
    private final ObjectMapper json;
    private final CatalogService catalog;

    public PortalServiceImpl(ClassroomRepository classrooms, AssignmentRepository assignments,
                             QuizRepository quizzes, QuizMaterialRepository quizMaterials, EnrollmentRepository enrollments,
                             AccountRepository accounts, QuizAttemptRepository quizAttempts,
                             CompletionRecordRepository assignmentCompletions, ObjectMapper json, CatalogService catalog) {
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
        return new ClassroomResponse(value.getId(), value.getInviteCode(), value.getInstructorId(), value.getName(),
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
        return requireActive(requireOwner(classrooms.lockForUse(classId).orElseThrow(ResourceNotFoundException::new), owner));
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
                value.getStatus().value(), Objects.toString(value.getDue(), ""), decode(value.getLessonIds(), new TypeReference<>() {
        }),
                decode(value.getLessonConfigs(), new TypeReference<>() {
                }), archiveTime(value.getArchivedAt()));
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
                value.getStatus().value(), Objects.toString(value.getDue(), ""), decode(value.getQuestions(), new TypeReference<>() {
        }),
                value.getCreatedAt().toInstant().toString(), value.getUpdatedAt().toInstant().toString(), materialIds, archiveTime(value.getArchivedAt()));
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
        var gradedByClass = assigned.stream().filter(assignment -> assignment.getStatus() != AssignmentStatus.DRAFT)
                .collect(Collectors.groupingBy(Assignment::getClassId));
        var scores = quizAttempts.findBestScores(classIds, userIds).stream()
                .collect(Collectors.groupingBy(score -> new StudentClass(score.getUserId(), score.getClassId()),
                        Collectors.mapping(QuizAttemptRepository.BestScore::getScore, Collectors.toList())));
        var gradedIds = gradedByClass.values().stream().flatMap(List::stream).map(Assignment::getId).toList();
        var completions = assignmentCompletions.findAllByAssignmentIdInAndUserIdIn(gradedIds, userIds).stream()
                .collect(Collectors.groupingBy(CompletionRecord::getUserId));
        var students = enrolled.stream().sorted(Comparator.comparing(row -> accountById.get(row.getUserId()).getName()))
                .map(row -> {
                    var account = accountById.get(row.getUserId());
                    return studentResponse(row.getId(), row.getClassId(), account.getName(), account.getEmail(),
                            scores.getOrDefault(new StudentClass(row.getUserId(), row.getClassId()), List.of()),
                            gradedByClass.getOrDefault(row.getClassId(), List.of()), completions.getOrDefault(row.getUserId(), List.of()));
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
        var assigned = assignments.findAllByClassIdAndStatusNot(classId, AssignmentStatus.DRAFT);
        var scores = quizAttempts.findBestScores(List.of(classId), List.of(userId)).stream()
                .map(QuizAttemptRepository.BestScore::getScore).toList();
        var completions = assignmentCompletions.findAllByAssignmentIdInAndUserId(
                assigned.stream().map(Assignment::getId).toList(), userId);
        return studentResponse(enrollmentId, classId, name, email, scores, assigned, completions);
    }

    private StudentProgressResponse studentResponse(String enrollmentId, String classId, String name, String email,
                                                    List<Integer> scores, List<Assignment> assigned, List<CompletionRecord> completions) {
        var completedByAssignment = completions.stream().collect(Collectors.groupingBy(CompletionRecord::getAssignmentId));
        int required = 0;
        int finished = 0;
        for (Assignment assignment : assigned) {
            List<?> lessonIds = (List<?>) decode(assignment.getLessonIds());
            required += lessonIds.size();
            finished += completedByAssignment.getOrDefault(assignment.getId(), List.of()).stream()
                    .map(CompletionRecord::getLessonId).filter(lessonIds::contains).count();
        }
        var average = scores.stream().mapToInt(Integer::intValue).average();
        return new StudentProgressResponse(enrollmentId, classId, name, email,
                average.isPresent() ? Math.round(average.getAsDouble()) : null, scores.size(), finished, required,
                required == 0 ? null : Math.round(finished * 100.0 / required));
    }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId) {
        return learnerAssignment(userId, assignmentId, lessonId, true);
    }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId, boolean requireOpen) {
        // All write paths acquire the classroom before its assignment or quiz.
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
        String due = value.getDue();
        if (!due.isEmpty() && LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).isAfter(LocalDate.parse(due)))
            throw ApplicationException.validationFailed("Bài giao đã quá hạn.");
        return value;
    }
}
