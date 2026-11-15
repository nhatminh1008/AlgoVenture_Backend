package edu.algoventure.repository;

import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AcceptedAttemptRepository extends JpaRepository<AcceptedAttempt, AcceptedAttemptId> {
  List<AcceptedAttempt> findTop50ByUserIdAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(String userId);
  List<AcceptedAttempt> findTop50ByUserIdAndAssignmentIdIsNullAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(String userId);

  @Query("""
      select attempt from AcceptedAttempt attempt
      where attempt.userId = :userId and attempt.assignmentId in :assignmentIds
        and attempt.receiptRecorded = true and attempt.completedAt is not null
      """)
  List<AcceptedAttempt> findAssignmentReceipts(String userId, List<String> assignmentIds);
}
