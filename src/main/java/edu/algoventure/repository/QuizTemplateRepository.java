package edu.algoventure.repository;

import edu.algoventure.model.QuizTemplate;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface QuizTemplateRepository extends JpaRepository<QuizTemplate, String> {
    List<QuizTemplate> findAllByInstructorIdAndArchivedAtIsNullOrderByTitleAscIdAsc(String instructorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<QuizTemplate> findByIdAndInstructorIdAndArchivedAtIsNull(String id, String instructorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<QuizTemplate> findByIdAndInstructorId(String id, String instructorId);
}
