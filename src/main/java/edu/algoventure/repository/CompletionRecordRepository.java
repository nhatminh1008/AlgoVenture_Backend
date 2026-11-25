package edu.algoventure.repository;

import edu.algoventure.model.CompletionRecord;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CompletionRecordRepository extends JpaRepository<CompletionRecord, String> {
    @Query("select c from CompletionRecord c where c.userId = :userId and c.assignmentId is null and c.awardRecorded = true order by c.lessonId, c.stage")
    List<CompletionRecord> findAllByUserIdOrderByLessonIdAscStageAsc(String userId);

    @Query("select c from CompletionRecord c where c.assignmentId = :assignmentId and c.userId = :userId and c.awardRecorded = true")
    List<CompletionRecord> findAllByAssignmentIdAndUserId(String assignmentId, String userId);

    @Query("select c from CompletionRecord c where c.assignmentId in :assignmentIds and c.userId = :userId and c.awardRecorded = true")
    List<CompletionRecord> findAllByAssignmentIdInAndUserId(List<String> assignmentIds, String userId);

    List<CompletionRecord> findAllByAssignmentIdInAndUserIdIn(List<String> assignmentIds, List<String> userIds);

    Optional<CompletionRecord> findByAssignmentIdAndUserIdAndLessonId(String assignmentId, String userId, String lessonId);
}
