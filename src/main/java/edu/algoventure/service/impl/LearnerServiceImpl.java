package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.JoinClassRequest;
import edu.algoventure.dto.request.SubmitQuizRequest;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.dto.response.LearnerClassResponse;
import edu.algoventure.dto.response.LearnerQuestionResponse;
import edu.algoventure.dto.response.QuizOptionResponse;
import edu.algoventure.dto.response.QuizQuestionResponse;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizSubmissionAnswerResponse;
import edu.algoventure.dto.response.QuizSubmissionResponse;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Assignment;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.model.Enrollment;
import edu.algoventure.model.Quiz;
import edu.algoventure.model.QuizAttempt;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.QuizAttemptRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AchievementService;
import edu.algoventure.service.LearnerService;
import edu.algoventure.service.PortalService;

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

  private final AccountService users;
  private final ClassroomRepository classrooms;
  private final EnrollmentRepository enrollments;

  private final AccountRepository accounts;
  private final AssignmentRepository assignments;
  private final CompletionRecordRepository completions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final GameChallengeRepository gameChallenges;
  private final QuizRepository quizzes;
  private final QuizAttemptRepository attempts;
  private final AchievementService achievements;

  public String user(Authentication a) {
    return users.idByEmail(a.getName());
  }

    public void enrolled(String uid, String cid) {
        if (!enrollments.existsByUserIdAndClassId(uid, cid)) throw new ResourceNotFoundException();
  }

    public LearnerClassResponse classroom(String uid, String cid) {
    return classrooms.findLearnerClasses(uid).stream().filter(row -> cid.equals(row.getId()))
        .findFirst().map(this::classroomResponse).orElseThrow(ResourceNotFoundException::new);
  }

   @Transactional(readOnly = true)
  public List<LearnerClassResponse> classes(Authentication a) {
        String uid = user(a);
    return classrooms.findLearnerClasses(uid).stream().map(this::classroomResponse).toList();
  }

    public LearnerClassResponse join(Authentication a,  JoinClassRequest v) {
        String uid = user(a);
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
    var classroom = classrooms.findByInviteCode(v.getCode().toUpperCase(Locale.ROOT))
        .orElseThrow(() -> ApplicationException.validationFailed("Mã mời không tồn tại."));
    if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    String cid = classroom.getId();
        if (enrollments.existsByUserIdAndClassId(uid, cid))
            throw ApplicationException.validationFailed("Bạn đã tham gia lớp này.");
        enrollments.saveAndFlush(new Enrollment(s.id(), cid, uid));
        achievements.joinedClassroom(uid);
        return classroom(uid, cid);
  }

    public void leave(Authentication a, String cid) {
        String uid = user(a);
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
        var enrollment = enrollments.findByUserIdAndClassId(uid, cid).orElseThrow(ResourceNotFoundException::new);
    s.activeClassForWrite(cid);
    enrollments.delete(enrollment);
    enrollments.flush();
  }

  private LearnerClassResponse classroomResponse(ClassroomRepository.LearnerClass row) {
    return new LearnerClassResponse(row.getId(), row.getTitle(), row.getInstructorName(),
        row.getCreatedAt().toInstant().toString(),
        row.getArchivedAt() == null ? null : row.getArchivedAt().toInstant().toString());
  }

  public String deadline(Object date, java.time.LocalTime time) {
        String text = Objects.toString(date, "");
        return text.isEmpty() ? "" : ClassroomDeadline.cutoff(LocalDate.parse(text), time).toString();
  }

  private void beforeDue(QuizResponse quiz) {
    String due = deadline(quiz.getDue(), quiz.getDueTime());
    if (!due.isEmpty() && !Instant.now().isBefore(Instant.parse(due)))
      throw ApplicationException.validationFailed("Bài đã quá hạn. Không thể nộp thêm lượt làm bài.");
  }

  private void requireQuizAttemptAvailable(String quizId, String userId) {
    if (attempts.existsByUserIdAndQuizId(userId, quizId))
      throw ApplicationException.resourceConflict("No quiz attempts remaining.");
  }

  private LearnerAssignmentResponse quizItem(QuizResponse quiz, boolean reveal, String classArchivedAt) {
    var questions = quiz.getQuestions().stream().map(question -> new LearnerQuestionResponse(
        question.getId(), question.getPrompt(), question.getOptions().stream().map(QuizOptionResponse::getText).toList(),
        question.getPoints(), reveal ? correctIndex(question) : null, reveal ? question.getExplanation() : null)).toList();
    return new LearnerAssignmentResponse(quiz.getId(), quiz.getClassId(), quiz.getTitle(), quiz.getDescription(),
        deadline(quiz.getDue(), quiz.getDueTime()), "quiz", List.of(), questions, null, null, null,
        quiz.getArchivedAt() == null ? classArchivedAt : quiz.getArchivedAt(),
        quiz.getDueTime() != null, quiz.getMaxAttempts(), quiz.getAllowRetake(), null);
  }

  private int correctIndex(QuizQuestionResponse question) {
    var options = question.getOptions();
    for (int index = 0; index < options.size(); index++) {
      if (options.get(index).getId().equals(question.getCorrectOptionId())) return index;
    }
    return -1;
  }

  private LearnerAssignmentResponse challengeItem(AssignmentResponse assignment, List<String> completed,
      LessonCompletionSnapshot progress, String classArchivedAt, Map<String, Set<Integer>> startedStages) {
    return new LearnerAssignmentResponse(assignment.getId(), assignment.getClassId(), assignment.getTitle(),
        assignment.getDescription(), deadline(assignment.getDue(), assignment.getDueTime()), "challenge", assignment.getLessonIds(),
        List.of(), assignment.getLessonConfigs(), completed, progress == null ? null : progress.linkedLevels(),
        assignment.getArchivedAt() == null ? classArchivedAt : assignment.getArchivedAt(),
        assignment.getDueTime() != null, assignment.getMaxAttempts(), assignment.getAllowRetake(), startedStages);
  }

  private Assignment visibleAssignment(String uid, String id) {
    var assignment = assignments.findById(id).filter(row -> row.getStatus() != AssignmentStatus.DRAFT)
        .orElseThrow(ResourceNotFoundException::new);
    enrolled(uid, assignment.getClassId());
    if (!assignment.getRecipientUserIds().contains(uid)) throw new ResourceNotFoundException();
    return assignment;
  }

  private Optional<Quiz> visibleQuiz(String id) {
    return quizzes.findById(id).filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT);
  }

  @Transactional(readOnly = true)
  public List<LearnerAssignmentResponse> assignments(Authentication a, String cid) {
        String uid = user(a);
        enrolled(uid, cid);
    var result = new ArrayList<LearnerAssignmentResponse>();
    String archivedAt = classArchivedAt(cid);
    if (archivedAt != null) {
      var archivedQuizzes = quizzes.findAllByClassIdInOrderByCreatedAt(List.of(cid)).stream()
          .filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT).toList();
      s.quizResponses(archivedQuizzes).forEach(quiz -> result.add(quizItem(quiz, false, archivedAt)));
    } else {
      s.quizResponses(quizzes.findAllByClassIdAndStatusAndArchivedAtIsNullOrderByCreatedAt(cid, QuizStatus.PUBLISHED))
          .forEach(quiz -> result.add(quizItem(quiz, false, null)));
    }
    var active = assignments.findStudentAssignments(cid, uid, archivedAt == null);
    var assignmentIds = active.stream().map(Assignment::getId).toList();
    var byAssignment = completions.findAllByAssignmentIdInAndUserId(assignmentIds, uid).stream()
        .collect(Collectors.groupingBy(CompletionRecord::getAssignmentId));
    var linkedProgress = linkedAssignmentProgress(uid, assignmentIds);
    var starts = assignmentStarts(uid, assignmentIds);
    for (Assignment assignment : active) {
      result.add(challengeItem(s.assignment(assignment),
          completedLessons(byAssignment.getOrDefault(assignment.getId(), List.of())),
          linkedProgress.get(assignment.getId()), archivedAt, starts.getOrDefault(assignment.getId(), Map.of())));
    }
    return result;
  }

   @Transactional(readOnly = true)
  public LearnerAssignmentResponse assignment(Authentication a, String id) {
    String uid = user(a);
    var quiz = visibleQuiz(id);
    if (quiz.isPresent()) {
      var entity = quiz.get();
      enrolled(uid, entity.getClassId());
      var response = s.quiz(entity);
      var archivedAt = classArchivedAt(entity.getClassId());
      var expiry = ClassroomDeadline.cutoff(entity.getDue(), entity.getDueTime());
      boolean open = archivedAt == null && entity.getArchivedAt() == null && entity.getStatus() == QuizStatus.PUBLISHED
          && (expiry == null || Instant.now().isBefore(expiry));
      boolean submitted = attempts.existsByUserIdAndQuizId(uid, id);
      if (open && submitted) throw ApplicationException.resourceConflict("No quiz attempts remaining.");
      return quizItem(response, submitted, archivedAt);
    }
    var assignment = visibleAssignment(uid, id);
    return challengeItem(s.assignment(assignment),
        completedLessons(completions.findAllByAssignmentIdAndUserId(id, uid)),
        linkedAssignmentProgress(uid, List.of(id)).get(id), classArchivedAt(assignment.getClassId()),
        assignmentStarts(uid, List.of(id)).getOrDefault(id, Map.of()));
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
                Collectors.mapping(start -> !start.getLessonId().startsWith("linked-") ? 1 : switch (start.getDifficulty()) {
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

  public QuizSubmissionResponse submit(Authentication a, String id, SubmitQuizRequest v) {
    String uid = user(a);
    accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
    var classroom = classrooms.lockForQuiz(id, uid);
    var quizRow = quizzes.lockForSubmission(id, uid).filter(quiz -> quiz.getStatus() != QuizStatus.DRAFT);
    if (quizRow.isEmpty()) {
      var assignment = visibleAssignment(uid, id);
      if (assignment.getArchivedAt() != null || classArchivedAt(assignment.getClassId()) != null)
        throw ApplicationException.resourceConflict("Lớp hoặc bài giao đã lưu trữ.");
      if (assignment.getStatus() == AssignmentStatus.CLOSED)
        throw ApplicationException.resourceConflict("Bài giao đã đóng.");
      throw ApplicationException.validationFailed("Hãy hoàn thành các màn chơi được giao.");
    }
    var old = attempts.findByUserIdAndClientId(uid, v.getClientAttemptId().toString());
    if (old.isPresent()) {
            if (!id.equals(old.get().getQuizId()))
                throw ApplicationException.validationFailed("Mã lượt nộp đã được sử dụng.");
      return s.decode(old.get().getResult(), QuizSubmissionResponse.class);
    }
    if (classroom.orElseThrow(ResourceNotFoundException::new).getArchivedAt() != null || quizRow.get().getArchivedAt() != null)
      throw ApplicationException.resourceConflict("Lớp hoặc bài giao đã lưu trữ.");
    if (quizRow.get().getStatus() == QuizStatus.CLOSED)
      throw ApplicationException.resourceConflict("Bài giao đã đóng.");
    var quiz = s.quiz(quizRow.get());
    beforeDue(quiz);
    requireQuizAttemptAvailable(id, uid);
    var questions = quiz.getQuestions();
        Map<String, Integer> input = new HashMap<>();
    Set<String> ids = questions.stream().map(QuizQuestionResponse::getId).collect(Collectors.toSet());
        Set<String> seen = new HashSet<>();
        for (var answer : v.getAnswers()) {
            if (!ids.contains(answer.getQuestionId()) || !seen.add(answer.getQuestionId()))
                throw ApplicationException.validationFailed("Câu trả lời bị trùng hoặc không thuộc bài.");
            input.put(answer.getQuestionId(), answer.getSelectedIndex());
    }
        int correct = 0, earned = 0, totalPoints = 0;
        var answers = new ArrayList<QuizSubmissionAnswerResponse>();
        for (var question : questions) {
      var options = question.getOptions();
            Integer index = input.get(question.getId());
            if (index != null && index >= options.size())
                throw ApplicationException.validationFailed("Lựa chọn không hợp lệ.");
            int points = question.getPoints();
            totalPoints += points;
            if (index != null && index == correctIndex(question)) {
                correct++;
                earned += points;
            }
      answers.add(new QuizSubmissionAnswerResponse(question.getId(), index));
    }
        int score = (int) Math.round(earned * 100.0 / totalPoints);
        String attempt = s.id();
    var submittedAt = OffsetDateTime.now(ZoneOffset.UTC);
    var result = new QuizSubmissionResponse(attempt, id, submittedAt.toInstant().toString(),
        answers, correct, questions.size(), score);
    attempts.save(new QuizAttempt(attempt, uid, id, v.getClientAttemptId().toString(), submittedAt, s.encode(result), score));
    achievements.submittedQuiz(uid, correct == questions.size());
    return result;
  }

   @Transactional(readOnly = true)
  public List<QuizSubmissionResponse> attempts(Authentication a, String id) {
    String uid = user(a);
    var quiz = visibleQuiz(id);
    if (quiz.isEmpty()) {
      visibleAssignment(uid, id);
      return List.of();
    }
    enrolled(uid, quiz.get().getClassId());
    return attempts.findAllByUserIdAndQuizIdOrderBySubmittedAtDescIdDesc(uid, id).stream()
        .map(attempt -> s.decode(attempt.getResult(), QuizSubmissionResponse.class)).toList();
  }
}
