package edu.algoventure.repository;

import edu.algoventure.enums.QuizStatus;
import edu.algoventure.model.Quiz;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface QuizRepository extends JpaRepository<Quiz,String> {
  Optional<Quiz> findByIdAndClassId(String id, String classId);
  List<Quiz> findAllByClassIdInOrderByCreatedAt(List<String> classIds);

  Optional<Quiz> findByIdAndStatus(String id, QuizStatus status);
  List<Quiz> findAllByClassIdAndStatusOrderByCreatedAt(String classId, QuizStatus status);
  boolean existsByClassId(String classId);
}
