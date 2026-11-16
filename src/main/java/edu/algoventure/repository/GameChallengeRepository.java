package edu.algoventure.repository;

import edu.algoventure.model.GameChallenge;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameChallengeRepository extends JpaRepository<GameChallenge, String> {
    boolean existsByIdAndLessonId(String id, String lessonId);
    boolean existsByUserIdAndLessonIdAndAssignmentIdIsNull(String userId, String lessonId);
}
