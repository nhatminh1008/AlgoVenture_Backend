package edu.algoventure.repository;

import edu.algoventure.model.GameChallenge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Objects;
import java.util.Optional;

public interface GameChallengeRepository extends JpaRepository<GameChallenge, String> {
    boolean existsByIdAndLessonId(String id, String lessonId);
    boolean existsByUserIdAndLessonIdAndAssignmentIdIsNull(String userId, String lessonId);

    long countByAssignmentIdAndUserIdAndLessonId(String assignmentId, String userId, String lessonId);

    long countByAssignmentIdAndUserIdAndLessonIdAndDifficulty(
            String assignmentId, String userId, String lessonId, String difficulty);

    default Optional<GameChallenge> findIssued(String attemptId, String userId, String lessonId, String assignmentId) {
        return findById(attemptId).filter(row -> userId.equals(row.getUserId())
                && lessonId.equals(row.getLessonId()) && Objects.equals(assignmentId, row.getAssignmentId()));
    }
}
