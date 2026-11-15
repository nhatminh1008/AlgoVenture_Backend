package edu.algoventure.repository;

import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LearningAttemptRepository extends JpaRepository<LearningAttempt, LearningAttemptId> {
    List<LearningAttempt> findAllByUserIdInOrderByReceivedAt(List<String> userIds);
}
