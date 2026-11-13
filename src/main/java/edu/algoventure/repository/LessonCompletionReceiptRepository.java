package edu.algoventure.repository;

import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LessonCompletionReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LessonCompletionReceiptRepository extends JpaRepository<LessonCompletionReceipt, LearningAttemptId> {}
