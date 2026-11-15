package edu.algoventure.repository;

import edu.algoventure.model.CompletionRecord;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CompletionRecordRepository extends JpaRepository<CompletionRecord, String> {
    @Query("select c from CompletionRecord c where c.userId = :userId and c.assignmentId is null and c.awardRecorded = true order by c.lessonId, c.stage")
    List<CompletionRecord> findAllByUserIdOrderByLessonIdAscStageAsc(String userId);

    @Query("select count(c) > 0 from CompletionRecord c where c.userId = :userId and c.lessonId = :lessonId and c.stage = :stage and c.assignmentId is null and c.awardRecorded = true")
    boolean existsByUserIdAndLessonIdAndStage(String userId, String lessonId, int stage);

    @Query("select count(c) > 0 from CompletionRecord c where c.userId = :userId and c.lessonId = :lessonId and c.assignmentId is null and c.awardRecorded = true")
    boolean existsByUserIdAndLessonId(String userId, String lessonId);

    @Query("select c from CompletionRecord c where c.assignmentId = :assignmentId and c.userId = :userId and c.awardRecorded = true")
    List<CompletionRecord> findAllByAssignmentIdAndUserId(String assignmentId, String userId);

    @Query("select c from CompletionRecord c where c.assignmentId in :assignmentIds and c.userId = :userId and c.awardRecorded = true")
    List<CompletionRecord> findAllByAssignmentIdInAndUserId(List<String> assignmentIds, String userId);

    @Query("select c from CompletionRecord c where c.assignmentId in :assignmentIds and c.userId in :userIds and c.awardRecorded = true")
    List<CompletionRecord> findAllByAssignmentIdInAndUserIdIn(List<String> assignmentIds, List<String> userIds);

    Optional<CompletionRecord> findByAssignmentIdAndUserIdAndLessonId(String assignmentId, String userId, String lessonId);

    @Query("""
            select c.userId as userId,
                case when c.lessonId like 'linked-%' then max(c.completedAt) else min(c.completedAt) end as completedAt
            from CompletionRecord c
            where c.userId in :userIds and c.assignmentId is null and c.awardRecorded = true
              and (c.lessonId not like 'linked-%' or c.stage in (1, 2, 3))
            group by c.userId, c.lessonId
            having c.lessonId not like 'linked-%' or count(distinct c.stage) = 3
            """)
    List<LeaderboardCompletion> findLeaderboardCompletions(List<String> userIds);

    interface LeaderboardCompletion {
        String getUserId();

        Instant getCompletedAt();
    }
}
