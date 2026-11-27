package edu.algoventure.repository;

import edu.algoventure.model.GameChallenge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public interface GameChallengeRepository extends JpaRepository<GameChallenge, String> {
    boolean existsByIdAndLessonId(String id, String lessonId);
    boolean existsByUserIdAndLessonIdAndAssignmentIdIsNull(String userId, String lessonId);

    boolean existsByAssignmentIdAndUserIdAndLessonId(String assignmentId, String userId, String lessonId);
    boolean existsByAssignmentIdAndUserIdAndLessonIdAndDifficulty(
            String assignmentId, String userId, String lessonId, String difficulty);

    @Query("""
            select distinct challenge.assignmentId as assignmentId, challenge.lessonId as lessonId,
                   challenge.difficulty as difficulty
            from GameChallenge challenge
            where challenge.userId = :userId and challenge.assignmentId in :assignmentIds
            """)
    List<AssignmentStart> findAssignmentStarts(String userId, List<String> assignmentIds);

    interface AssignmentStart {
        String getAssignmentId();
        String getLessonId();
        String getDifficulty();
    }

    default Optional<GameChallenge> findIssued(String attemptId, String userId, String lessonId, String assignmentId) {
        return findById(attemptId).filter(row -> userId.equals(row.getUserId())
                && lessonId.equals(row.getLessonId()) && Objects.equals(assignmentId, row.getAssignmentId()));
    }
}
