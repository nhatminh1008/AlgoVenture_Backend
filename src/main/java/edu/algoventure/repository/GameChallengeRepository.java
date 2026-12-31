package edu.algoventure.repository;

import edu.algoventure.model.GameChallenge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.time.Instant;

public interface GameChallengeRepository extends JpaRepository<GameChallenge, String> {
    boolean existsByIdAndLessonId(String id, String lessonId);
    boolean existsByUserIdAndLessonIdAndAssignmentIdIsNull(String userId, String lessonId);

    boolean existsByAssignmentIdAndUserIdAndLessonId(String assignmentId, String userId, String lessonId);
    boolean existsByAssignmentIdAndUserIdAndLessonIdAndDifficulty(
            String assignmentId, String userId, String lessonId, String difficulty);

    @Query("""
            select distinct challenge.assignmentId as assignmentId, challenge.lessonId as lessonId,
                   challenge.difficulty as difficulty, challenge.classroomStage as classroomStage
            from GameChallenge challenge
            where challenge.userId = :userId and challenge.assignmentId in :assignmentIds
            """)
    List<AssignmentStart> findAssignmentStarts(String userId, List<String> assignmentIds);

    interface AssignmentStart {
        String getAssignmentId();
        String getLessonId();
        String getDifficulty();
        Integer getClassroomStage();
    }

    @Query(value = """
            select challenge.user_id as "userId", challenge.assignment_id as "assignmentId", challenge.lesson_id as "lessonId",
                   max(challenge.issued_at) as "latestIssuedAt"
              from game_challenges challenge
             where challenge.user_id in (:userIds) and challenge.assignment_id in (:assignmentIds)
             group by challenge.user_id, challenge.assignment_id, challenge.lesson_id
            """, nativeQuery = true)
    List<AssignedPracticeStart> findAssignedPracticeStarts(List<String> userIds, List<String> assignmentIds);

    interface AssignedPracticeStart {
        String getUserId();
        String getAssignmentId();
        String getLessonId();
        Instant getLatestIssuedAt();
    }

    default Optional<GameChallenge> findIssued(String attemptId, String userId, String lessonId, String assignmentId) {
        return findById(attemptId).filter(row -> userId.equals(row.getUserId())
                && lessonId.equals(row.getLessonId()) && Objects.equals(assignmentId, row.getAssignmentId()));
    }
}
