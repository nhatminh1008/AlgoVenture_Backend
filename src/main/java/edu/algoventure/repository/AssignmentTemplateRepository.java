package edu.algoventure.repository;

import edu.algoventure.model.AssignmentTemplate;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface AssignmentTemplateRepository extends JpaRepository<AssignmentTemplate, String> {
    List<AssignmentTemplate> findAllByInstructorIdOrderByTitleAscIdAsc(String instructorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AssignmentTemplate> findByIdAndInstructorId(String id, String instructorId);
}
