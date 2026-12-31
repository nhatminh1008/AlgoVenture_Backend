package edu.algoventure.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.JoinClassRequest;
import edu.algoventure.dto.request.SubmitQuizRequest;
import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.dto.response.LearnerClassResponse;
import edu.algoventure.dto.response.LearnerQuestionResponse;
import edu.algoventure.dto.response.QuizQuestionResponse;
import edu.algoventure.dto.response.QuizSubmissionResponse;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.Quiz;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.ClassroomJoinCodeService;
import edu.algoventure.service.ClassroomLifecycle;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AchievementService;
import edu.algoventure.service.LearnerService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.QuizSessions;

import java.time.*;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class LearnerServiceImpl implements LearnerService {

  private final PortalService s;
  private final ClassroomLifecycle lifecycle;

  private final AccountService users;
  private final ClassroomRepository classrooms;
  private final ClassroomJoinCodeService joinCodes;
  private final EnrollmentRepository enrollments;

  private final AccountRepository accounts;
  private final AssignmentRepository assignments;
  private final CompletionRecordRepository completions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final GameChallengeRepository gameChallenges;
  private final QuizRepository quizzes;
  private final QuizSessions sessions;
  private final QuizAttemptRepository attempts;
  private final AchievementService achievements;

  public String user(Authentication a) {
    return users.idByEmail(a.getName());
  }

  private void enrolled(String uid, String cid) {
        if (!enrollments.existsByUserIdAndClassId(uid, cid)) throw new ResourceNotFoundException();
  }

  private LearnerClassResponse classroom(String uid, String cid) {
    return classrooms.findLearnerClass(uid, cid)
        .map(this::classroomResponse).orElseThrow(ResourceNotFoundException::new);
  }

   @Transactional(readOnly = true)
  public List<LearnerClassResponse> classes(Authentication a) {
        String uid = user(a);
    return classrooms.findLearnerClasses(uid).stream().map(this::classroomResponse).toList();
  }

    public LearnerClassResponse join(Authentication a,  JoinClassRequest v) {
        String uid = user(a);
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
    String cid = joinCodes.requireUsableClass(v.getCode()).getId();
        if (enrollments.existsByUserIdAndClassId(uid, cid))
            throw ApplicationException.validationFailed("Bạn đã tham gia lớp này.");
        lifecycle.checkReentry(cid, uid);
        enrollments.saveAndFlush(new Enrollment(s.id(), cid, uid));
        achievements.joinedClassroom(uid);
        return classroom(uid, cid);
  }

  public void leave(Authentication a, String cid, String confirmedWork) {
    String uid = user(a);
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
    var enrollment = enrollments.findByUserIdAndClassId(uid, cid).orElseThrow(ResourceNotFoundException::new);
    var room = classrooms.lockForUpdate(cid).orElseThrow(ResourceNotFoundException::new);
    if (room.getLockedAt() != null) throw ApplicationException.classroomLocked();
    if (room.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    lifecycle.confirmLeave(cid, uid, confirmedWork);
    lifecycle.leave(cid, uid, false, null);
    enrollments.delete(enrollment);
    enrollments.flush();
  }

  private LearnerClassResponse classroomResponse(ClassroomRepository.LearnerClass row) {
    return new LearnerClassResponse(row.getId(), row.getTitle(), row.getInstructorName(),
        row.getJoinedAt() == null ? null : row.getJoinedAt().toInstant().toString(),
        row.getArchivedAt() == null ? null : row.getArchivedAt().toInstant().toString(),
        row.getLockedAt() == null ? null : row.getLockedAt().toInstant().toString());
  }

  // Class browsing and GET detail never consume a slot or return an in-progress paper.
  private LearnerAssignmentResponse quizItem(Quiz quiz, String uid, boolean detail, String classArchivedAt, Instant start) {
    boolean published = quiz.getStatus() == QuizStatus.CLOSED && quiz.isAnswersPublished()
        && !lifecycle.canceled(quiz.getId());
    List<LearnerQuestionResponse> review = published && detail ? sessions.review(quiz, uid) : List.of();
    var item = new LearnerAssignmentResponse(quiz.getId(), quiz.getClassId(), quiz.getTitle(), quiz.getDescription(),
        Objects.toString(ClassroomDeadline.cutoff(quiz.getDue(), quiz.getDueTime()), ""), "quiz", List.of(), review, null, null, null,
        quiz.getArchivedAt() == null ? classArchivedAt : quiz.getArchivedAt().toInstant().toString(),
        quiz.getDueTime() != null, quiz.getMaxAttempts(), quiz.isAllowRetake(), null);
    item.setQuestionCount(s.decode(quiz.getQuestions(), new TypeReference<List<QuizQuestionResponse>>() {}).size());
    item.setDurationMinutes(quiz.getDurationMinutes());
    item.setAnswersPublished(published);
    item.setQuizStarted(start != null);
    if (start != null) item.setQuizExpiresAt(Objects.toString(sessions.expiresAt(quiz, uid, start), null));
    return lifecycle.decorate(item, uid);
  }

  private LearnerAssignmentResponse challengeItem(Assignment assignment, List<String> completed,
      LessonCompletionSnapshot progress, String classArchivedAt, Map<String, Set<Integer>> startedStages) {
    List<String> lessons = s.decode(assignment.getLessonIds(), new TypeReference<>() {});
    var configs = s.deliveredLessonConfigs(assignment);
    for (String lesson : lessons) {
      if (!LessonConfiguration.isSearchOrGraph(lesson)) continue;
      var config = configs.computeIfAbsent(lesson, key -> new LinkedHashMap<>());
      config.putIfAbsent("difficulty", LessonConfiguration.assignedSearchOrGraphDifficulty(lesson, config).value());
    }
    return new LearnerAssignmentResponse(assignment.getId(), assignment.getClassId(), assignment.getTitle(),
        assignment.getDescription(), Objects.toString(ClassroomDeadline.cutoff(assignment.getDue(), assignment.getDueTime()), ""),
        "challenge", lessons, List.of(), configs, completed, progress == null ? null : progress.linkedLevels(),
        assignment.getArchivedAt() == null ? classArchivedAt : assignment.getArchivedAt().toInstant().toString(),
        assignment.getDueTime() != null, assignment.getMaxAttempts(), assignment.isAllowRetake(), startedStages);
  }

  private Assignment visibleAssignment(String uid, String id) {
    var assignment = assignments.findForRecipient(id, uid).orElseThrow(ResourceNotFoundException::new);
    enrolled(uid, assignment.getClassId());
    return assignment;
  }

  private Optional<Quiz> visibleQuiz(String uid, String id) {
    return quizzes.findForRecipient(id, uid);
  }

  @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  public List<LearnerAssignmentResponse> assignments(Authentication a, String cid) {
        String uid = user(a);
        enrolled(uid, cid);
    var result = new ArrayList<LearnerAssignmentResponse>();
    String archivedAt = classArchivedAt(cid);
    var quizStarts = sessions.activeStarts(cid, uid);
    quizzes.findLearnerQuizzes(cid, uid, true)
        .forEach(quiz -> result.add(quizItem(quiz, uid, false, archivedAt, quizStarts.get(quiz.getId()))));
    var active = assignments.findStudentAssignments(cid, uid, false);
    var assignmentIds = active.stream().map(Assignment::getId).toList();
    var byAssignment = completions.findAllByAssignmentIdInAndUserId(assignmentIds, uid).stream()
        .collect(Collectors.groupingBy(CompletionRecord::getAssignmentId));
    var linkedProgress = linkedAssignmentProgress(uid, assignmentIds);
    var starts = assignmentStarts(uid, assignmentIds);
    for (Assignment assignment : active) {
      result.add(lifecycle.decorate(challengeItem(assignment,
          completedLessons(byAssignment.getOrDefault(assignment.getId(), List.of())),
          linkedProgress.get(assignment.getId()), archivedAt, starts.getOrDefault(assignment.getId(), Map.of())), uid));
    }
    return result;
  }

  @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  public LearnerAssignmentResponse assignment(Authentication a, String id) {
    String uid = user(a);
    var quiz = visibleQuiz(uid, id);
    if (quiz.isPresent()) {
      var entity = quiz.get();
      enrolled(uid, entity.getClassId());
      var archivedAt = classArchivedAt(entity.getClassId());
      return quizItem(entity, uid, true, archivedAt, sessions.activeStarts(entity.getClassId(), uid).get(id));
    }
    var assignment = visibleAssignment(uid, id);
    return lifecycle.decorate(challengeItem(assignment,
        completedLessons(completions.findAllByAssignmentIdAndUserId(id, uid)),
        linkedAssignmentProgress(uid, List.of(id)).get(id), classArchivedAt(assignment.getClassId()),
        assignmentStarts(uid, List.of(id)).getOrDefault(id, Map.of())), uid);
  }

  private String classArchivedAt(String classId) {
    var classroom = classrooms.findById(classId).orElseThrow(ResourceNotFoundException::new);
    return classroom.getArchivedAt() == null ? null : classroom.getArchivedAt().toInstant().toString();
  }

  private List<String> completedLessons(List<CompletionRecord> entries) {
    return entries.stream().map(CompletionRecord::getLessonId).filter(s.catalog()::isCurrent).toList();
  }

  private Map<String, Map<String, Set<Integer>>> assignmentStarts(String userId, List<String> assignmentIds) {
    if (assignmentIds.isEmpty()) return Map.of();
    return gameChallenges.findAssignmentStarts(userId, assignmentIds).stream()
        .collect(Collectors.groupingBy(GameChallengeRepository.AssignmentStart::getAssignmentId,
            Collectors.groupingBy(GameChallengeRepository.AssignmentStart::getLessonId,
                Collectors.mapping(start -> start.getClassroomStage()!=null ? start.getClassroomStage() :
                        !start.getLessonId().startsWith("linked-") ? 1 : switch (start.getDifficulty()) {
                  case "easy" -> 1;
                  case "medium" -> 2;
                  default -> 3;
                }, Collectors.toSet()))));
  }

  private Map<String, LessonCompletionSnapshot> linkedAssignmentProgress(String userId, List<String> assignmentIds) {
    if (assignmentIds.isEmpty()) return Map.of();
    var progress = new HashMap<String, LessonCompletionSnapshot>();
    for (var receipt : acceptedAttempts.findAssignmentReceipts(userId, assignmentIds)) {
      if (!receipt.getLessonId().startsWith("linked-")) continue;
      progress.computeIfAbsent(receipt.getAssignmentId(), id -> new LessonCompletionSnapshot(s.catalog()::isCurrent))
          .add(receipt.getLessonId(), receipt.getStage(), receipt.getCompletedAt());
    }
    return progress;
  }

  // In production the first short transaction must commit before waiting on a learner writer.
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.SUPPORTS)
  public QuizSubmissionResponse submit(Authentication a, String id, SubmitQuizRequest v) {
    String uid = user(a);
    sessions.receive(uid, id, v);
    return sessions.submit(uid, id, v);
  }

  public List<QuizSubmissionResponse> attempts(Authentication a, String id) {
    String uid = user(a);
    sessions.expireFor(uid, id);
    var quiz = visibleQuiz(uid, id);
    if (quiz.isEmpty()) {
      visibleAssignment(uid, id);
      return List.of();
    }
    enrolled(uid, quiz.get().getClassId());
    return attempts.findAllByUserIdAndQuizIdOrderBySubmittedAtDescIdDesc(uid, id).stream()
        .map(attempt -> sessions.visible(quiz.get(), attempt)).toList();
  }
}
