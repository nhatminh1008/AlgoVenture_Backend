package edu.algoventure.repository;

import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;
import edu.algoventure.dto.response.LessonAttemptScore;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AcceptedAttemptRepository extends JpaRepository<AcceptedAttempt, AcceptedAttemptId> {
  List<AcceptedAttempt> findTop50ByUserIdAndAssignmentIdIsNullAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(String userId);

  boolean existsByAssignmentIdAndUserIdAndLessonIdAndStageAndReceiptRecordedTrue(
          String assignmentId, String userId, String lessonId, int stage);

  @Query("""
      select attempt from AcceptedAttempt attempt
      where attempt.userId = :userId and attempt.assignmentId in :assignmentIds
        and attempt.receiptRecorded = true and attempt.completedAt is not null
      """)
  List<AcceptedAttempt> findAssignmentReceipts(String userId, List<String> assignmentIds);

  @Query(value = """
      select user_id as "userId", assignment_id as "assignmentId", lesson_id as "lessonId",
             min(completed_at) as "firstGradedAt", max(completed_at) as "latestGradedAt"
      from accepted_attempts
      where user_id in :userIds and assignment_id in :assignmentIds and receipt_recorded and completed_at is not null
      group by user_id, assignment_id, lesson_id
      """, nativeQuery = true)
  List<AssignmentActivity> findAssignmentActivity(List<String> userIds, List<String> assignmentIds);

  interface RecoveredScore {
    int getPoints();
    int getValidMoves();
    int getVerifiedErrors();
    int getStars();
  }

  @Query(value = """
      select points,valid_moves as "validMoves",verified_errors as "verifiedErrors",stars
      from classroom_game_receipts
      where user_id=:userId and client_attempt_id=:attemptId and stars is not null
      """, nativeQuery = true)
  java.util.Optional<RecoveredScore> recoverScore(String userId, String attemptId);

  default LessonAttemptScore confirmedScore(AcceptedAttempt receipt) {
    var recorded = receipt.attemptScore();
    if (receipt.getAssignmentId() == null || receipt.getTimeScore() != null || receipt.getScore() != null)
      return recorded;
    return recoverScore(receipt.getUserId(), receipt.getClientAttemptId())
        .map(s -> new LessonAttemptScore(receipt.getClientAttemptId(), null, s.getValidMoves(),
            s.getVerifiedErrors(), s.getPoints(), s.getStars(), s.getPoints())).orElse(recorded);
  }

  interface AssignmentActivity {
    String getUserId();
    String getAssignmentId();
    String getLessonId();
    Instant getFirstGradedAt();
    Instant getLatestGradedAt();
  }

  @Query(value = """
      select distinct challenge.difficulty from accepted_attempts receipt
      join game_challenges challenge on challenge.id = receipt.client_attempt_id
          and challenge.user_id = receipt.user_id and challenge.lesson_id = 'bubble'
      where receipt.user_id = :userId and receipt.lesson_id = 'bubble'
          and receipt.assignment_id is null and challenge.assignment_id is null and receipt.receipt_recorded
      """, nativeQuery = true)
  List<String> findCompletedBubbleDifficulties(String userId);

  interface MixedDifficulty {
    String getLessonId();
    String getDifficulty();
  }

  @Query(value = """
      select distinct receipt.lesson_id as "lessonId", challenge.difficulty as difficulty
      from accepted_attempts receipt
      join game_challenges challenge on challenge.id = receipt.client_attempt_id
          and challenge.user_id = receipt.user_id and challenge.lesson_id = receipt.lesson_id
      where receipt.user_id = :userId and receipt.lesson_id in ('stack-mixed', 'queue-mixed')
          and receipt.assignment_id is null and challenge.assignment_id is null and receipt.receipt_recorded
      """, nativeQuery = true)
  List<MixedDifficulty> findCompletedMapMixedDifficulties(String userId);
}
