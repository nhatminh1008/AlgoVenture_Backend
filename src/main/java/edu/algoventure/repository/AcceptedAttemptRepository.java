package edu.algoventure.repository;

import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.AcceptedAttemptId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AcceptedAttemptRepository extends JpaRepository<AcceptedAttempt, AcceptedAttemptId> {
    List<AcceptedAttempt> findTop50ByUserIdAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(String userId);
}
