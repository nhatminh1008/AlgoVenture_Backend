package edu.algoventure.repository;

import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;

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

  @Query("""
      select attempt.userId as userId, attempt.assignmentId as assignmentId, attempt.lessonId as lessonId,
             max(coalesce(attempt.timeScore, attempt.score)) as score, max(attempt.completedAt) as latestGradedAt
      from AcceptedAttempt attempt
      where attempt.userId in :userIds and attempt.assignmentId in :assignmentIds
        and attempt.receiptRecorded = true and attempt.completedAt is not null
        and (attempt.timeScore is not null or attempt.score is not null)
      group by attempt.userId, attempt.assignmentId, attempt.lessonId
      """)
  List<AssignmentLessonScore> findBestAssignmentScores(List<String> userIds, List<String> assignmentIds);

  interface AssignmentLessonScore {
    String getUserId();
    String getAssignmentId();
    String getLessonId();
    Integer getScore();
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
