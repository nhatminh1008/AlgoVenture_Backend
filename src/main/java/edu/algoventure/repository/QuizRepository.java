package edu.algoventure.repository;

import edu.algoventure.enums.QuizStatus;
import edu.algoventure.model.Quiz;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizRepository extends JpaRepository<Quiz, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Quiz> findByIdAndClassId(String id, String classId);

    List<Quiz> findAllByClassIdInOrderByCreatedAt(List<String> classIds);

    Optional<Quiz> findByClassIdAndIdAndStatusNot(String classId, String id, QuizStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select quiz from Quiz quiz where quiz.id = :id and exists (
                select 1 from Enrollment enrollment where enrollment.classId = quiz.classId and enrollment.userId = :userId)
            """)
    Optional<Quiz> lockForSubmission(String id, String userId);

    List<Quiz> findAllByClassIdAndStatusAndArchivedAtIsNullOrderByCreatedAt(String classId, QuizStatus status);

    boolean existsByClassId(String classId);
}
