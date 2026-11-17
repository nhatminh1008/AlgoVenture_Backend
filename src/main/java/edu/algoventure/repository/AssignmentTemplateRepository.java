package edu.algoventure.repository;

import edu.algoventure.model.AssignmentTemplate;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AssignmentTemplateRepository extends JpaRepository<AssignmentTemplate, String> {
    List<AssignmentTemplate> findAllByInstructorIdAndArchivedAtIsNullOrderByTitleAscIdAsc(String instructorId);
    boolean existsByIdAndInstructorIdAndArchivedAtIsNull(String id, String instructorId);

    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM assignment_templates
          WHERE instructor_id = :instructorId AND archived_at IS NULL
            AND assignment_template_title_key(title) = assignment_template_title_key(:title))
        """, nativeQuery = true)
    boolean activeTitleExists(String instructorId, String title);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AssignmentTemplate> findByIdAndInstructorId(String id, String instructorId);
}
