package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.InstructorStateResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.StudentProgressResponse;
import edu.algoventure.dto.response.StudentResultsResponse;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.Classroom;
import edu.algoventure.model.Quiz;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.EnrollmentRepository.RosterEntry;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.ClassroomLifecycle;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.ClassroomResults;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.time.OffsetDateTime;

import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static edu.algoventure.service.impl.InstructorProgressRules.*;

@Service
@Transactional
@RequiredArgsConstructor
public class PortalServiceImpl implements PortalService {
  private final ClassroomRepository classrooms;
  private final edu.algoventure.service.ClassroomLifecycle lifecycle;
  private final edu.algoventure.service.ClassroomGames classroomGames;
  private final AssignmentRepository assignments;
  private final QuizRepository quizzes;
  private final EnrollmentRepository enrollments;
  private final AccountRepository accounts;
  private final edu.algoventure.service.ClassroomResults gradebooks;
  private final ObjectMapper json;
  private final CatalogService catalog;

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
        value.getCreatedAt().toInstant().toString(), archiveTime(value.getArchivedAt()),
        archiveTime(value.getLockedAt()), archiveTime(value.getExportedAt()));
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
    if (classroom.getLockedAt() != null) throw ApplicationException.classroomLocked();
    if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    return classroom;
  }

  @Override
  public AssignmentResponse assignment(Assignment value) {
    Map<String,List<Integer>> scope = value.getStageScope() == null ? null
        : decode(value.getStageScope(), new TypeReference<>() {});
    return assignment(value, value.getRecipientUserIds().size(), scope);
  }

  private AssignmentResponse assignment(Assignment value, int recipientCount, Map<String,List<Integer>> scope) {
    List<String> ids = decode(value.getLessonIds(), new TypeReference<>() {});
    var configs = deliveredLessonConfigs(value);
    if (scope != null) {
      ids = ids.stream().filter(scope::containsKey).toList();
      configs = ClassroomLifecycle.scopedConfigs(ids, configs, scope);
    }
    return new AssignmentResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
        value.getStatus()==AssignmentStatus.CLOSED && lifecycle.canceled(value.getId()) ? "Canceled" : value.getStatus().value(),
        Objects.toString(value.getDue(), ""), value.getDueTime(), null, true, ids, configs, archiveTime(value.getArchivedAt()),
        value.getAssignmentTemplate().getId(), recipientCount, value.getParentId());
  }

  @Override
  public QuizResponse quiz(Quiz value) {
    return new QuizResponse(value.getId(), value.getClassId(), value.getTitle(), value.getDescription(),
                value.getStatus()==QuizStatus.CLOSED && lifecycle.canceled(value.getId()) ? "Canceled" : value.getStatus().value(),
                Objects.toString(value.getDue(), ""), value.getDueTime(), value.getMaxAttempts(), value.isAllowRetake(),
                value.isRecipientScoped() ? value.getRecipientUserIds().size() : null,
                decode(value.getQuestions(), new TypeReference<>() {
        }),
        value.getCreatedAt().toInstant().toString(), value.getUpdatedAt().toInstant().toString(), archiveTime(value.getArchivedAt()),
        value.getDurationMinutes(), value.isAnswersPublished(),value.isEverPublished(),value.getParentId());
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
    var quizRows = quizzes.findAllByClassIdInOrderByCreatedAt(classIds);
    return new InstructorStateResponse(owned.stream().map(this::classroom).toList(),
        assigned.stream().filter(assignment -> assignment.getStatus() != AssignmentStatus.DRAFT || assignment.getArchivedAt() == null)
            .map(this::assignment).toList(),
        quizResponses(quizRows.stream()
            .filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT || quiz.getArchivedAt() == null)
            .toList()), studentRows(owned, classIds));
  }

  @Override
  public StudentResultsResponse studentResults(String owner, String classId) {
    var owned = classId == null ? classrooms.findAllByInstructorIdOrderByCreatedAt(owner)
        : List.of(classrooms.findByIdAndInstructorId(classId, owner).orElseThrow(ResourceNotFoundException::new));
    if (owned.isEmpty()) return new StudentResultsResponse(List.of(), List.of());
    var classIds = owned.stream().map(Classroom::getId).toList();
    return new StudentResultsResponse(owned.stream().map(this::classroom).toList(), studentRows(owned, classIds));
  }

  private List<StudentProgressResponse> studentRows(List<Classroom> owned, List<String> classIds) {
    var enrolled = enrollments.findRoster(classIds);
    if (enrolled.isEmpty()) return List.of();
    var roster = enrolled.stream().collect(Collectors.groupingBy(RosterEntry::classId,Collectors.toMap(RosterEntry::userId, r->r)));
    var output = new ArrayList<StudentProgressResponse>();
    for (Classroom classroom : owned) {
      var members=roster.get(classroom.getId());
      if (members==null) continue;
      var book=gradebooks.load(classroom.getId(),null);
      var works=activeAndClosedWorks(book);
      for(var person:book.students()) {
        var entry=members.get(person.userId());
        if (entry!=null) output.add(summary(entry,person,works,classroom.getArchivedAt()!=null));
      }
    }
    output.sort(Comparator.comparing(StudentProgressResponse::getName).thenComparing(StudentProgressResponse::getId));
    return output;
  }

  @Override
  public StudentProgressResponse student(String enrollmentId, String userId, String classId, String name, String email) {
    var classroom=classrooms.findById(classId).orElseThrow(ResourceNotFoundException::new);
    var book=gradebooks.load(classId,userId);
    var status=accounts.findById(userId).orElseThrow(ResourceNotFoundException::new).getStatus();
    var entry=new RosterEntry(enrollmentId,userId,classId,name,email,status);
    return summary(entry,book.students().stream().findFirst().orElseThrow(ResourceNotFoundException::new),
        activeAndClosedWorks(book),classroom.getArchivedAt()!=null);
  }

  private Map<String,ClassroomResults.Work> activeAndClosedWorks(ClassroomResults.Gradebook book) {
    return book.works().stream().filter(w -> !w.canceled())
        .collect(Collectors.toMap(ClassroomResults.Work::id,w -> w));
  }

  private StudentProgressResponse summary(RosterEntry entry,ClassroomResults.Student student,
      Map<String,ClassroomResults.Work> works,boolean archived) {
    int required=0,finished=0,submitted=0,lateGames=0,lateQuizzes=0,lateLessons=0;
    LocalDate next=null;
    ClassroomResults.Result quizDue=null, gameDue=null;
    var now=Instant.now();
    for(var row:student.results()) {
      var work=works.get(row.id());
      if(work==null) continue;
      if(!archived && work.open() && InstructorProgressRules.upcoming(row,now)) {
        if(work.quiz() && (quizDue==null || row.dueAt().isBefore(quizDue.dueAt()))) quizDue=row;
        if(!work.quiz() && (gameDue==null || row.dueAt().isBefore(gameDue.dueAt()))) gameDue=row;
        LocalDate due=row.dueAt().minusNanos(row.preciseDeadline()?0:1).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        if(next==null || due.isBefore(next)) next=due;
      }
      // Makeup deadlines are actionable, but only the parent counts toward course progress.
      if(work.parentId()!=null) continue;
      int remaining=0;
      if(work.quiz()) {
        if(row.completed()) submitted++;
      } else {
        for(var lesson:work.stages().entrySet()) {
          required++;
          if(row.passed().getOrDefault(lesson.getKey(),List.of()).containsAll(lesson.getValue())) finished++;
          else remaining++;
        }
      }
      if(archived || !work.open() || row.completed() || row.dueAt()==null) continue;
      if(!row.dueAt().isAfter(now)) {
        if(work.quiz()) lateQuizzes++;
        else {lateGames++;lateLessons+=remaining;}
      }
    }
    return new StudentProgressResponse(entry.id(),entry.classId(),entry.name(),entry.email(),
        student.quizAverage(),submitted,finished,required,
        required==0?null:Math.round(finished*100.0/required),entry.userId(),lateGames,lateQuizzes,next,lateLessons,
        !entry.status().allowsAuthentication(),
        quizDue==null?null:quizDue.dueAt(),quizDue!=null && quizDue.preciseDeadline(),
        gameDue==null?null:gameDue.dueAt(),gameDue!=null && gameDue.preciseDeadline());
  }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId) {
    return learnerAssignment(userId, assignmentId, lessonId, true);
  }

    @Override
    public AssignmentResponse learnerAssignment(String userId, String assignmentId, String lessonId, boolean requireOpen) {
    return learnerAssignment(userId,assignmentId,lessonId,requireOpen,null);
  }

  @Override
  public AssignmentResponse learnerAssignment(String userId,String assignmentId,String lessonId,boolean requireOpen,Instant receivedAt) {
    // Acquire the classroom before its assignment or quiz.
    Classroom classroom = classrooms.lockForAssignment(assignmentId, userId).orElseThrow(ResourceNotFoundException::new);
    Assignment assignment = assignments.lockForSubmission(assignmentId, userId)
        .filter(row -> row.getStatus() != AssignmentStatus.DRAFT).orElseThrow(ResourceNotFoundException::new);
    // Count an unloaded roster in SQL; an already loaded one may have pending changes.
    var recipients = assignment.getRecipientUserIds();
    // The game engine checks omitted prerequisites against the original delivery and
    // applies the learner's effective scope separately in ClassroomGames.validate.
    AssignmentResponse value = assignment(assignment,
        Hibernate.isInitialized(recipients) ? recipients.size() : Hibernate.size(recipients), null);
    if (value.getLessonIds().stream().flatMap(lesson -> CatalogService.currentLessons(lesson).stream()).noneMatch(lessonId::equals))
      throw new ResourceNotFoundException();
    if (!requireOpen) return value;
    requireActive(classroom);
    if (assignment.getArchivedAt() != null) throw ApplicationException.resourceConflict("Bài giao đã lưu trữ.");
    if (assignment.getStatus() == AssignmentStatus.CLOSED && !classroomGames.receivedBeforeClose(assignmentId, receivedAt))
      throw ApplicationException.resourceConflict("Bài giao đã đóng.");
    lifecycle.requireOpen(assignment.getClassId(),assignmentId,userId);
    var due=lifecycle.cutoff(assignmentId,userId,ClassroomDeadline.cutoff(assignment.getDue(),assignment.getDueTime()));
    if (due!=null && !(receivedAt==null?Instant.now():receivedAt).isBefore(due))
      throw ApplicationException.validationFailed("Bài giao đã quá hạn.");
    classroomGames.requirePlaying(assignmentId,userId,receivedAt);
    return value;
  }

  @Override
  public AssignmentResponse learnerAssignmentForAttempt(String userId, String assignmentId, String lessonId, int stage) {
    // Serialize issuance until the challenge is saved, in the same lock order as completion.
    accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
    var assignment = learnerAssignment(userId, assignmentId, lessonId);
    return assignment;
  }

  @Override
  public void requireAssignmentAttemptUncompleted(AssignmentResponse assignment, String userId, String lessonId, int stage) {
    classroomGames.validate(assignment,userId,lessonId,stage);
  }
}
