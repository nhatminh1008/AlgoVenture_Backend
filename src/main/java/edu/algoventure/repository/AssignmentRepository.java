package edu.algoventure.repository;

import edu.algoventure.enums.AssignmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Assignment;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignmentRepository extends JpaRepository<Assignment, String> {
    List<Assignment> findAllByClassIdAndStatusNot(String classId, AssignmentStatus status);

    List<Assignment> findAllByClassId(String classId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Assignment> findByIdAndClassId(String id, String classId);

    List<Assignment> findAllByClassIdInOrderByTitle(List<String> classIds);

    boolean existsByClassId(String classId);

    List<Assignment> findAllByClassIdAndStatusAndArchivedAtIsNullOrderByTitle(String classId, AssignmentStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select assignment from Assignment assignment where assignment.id = :id and exists (
                select 1 from Enrollment enrollment where enrollment.classId = assignment.classId and enrollment.userId = :userId)
            """)
    Optional<Assignment> lockForSubmission(String id, String userId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select assignment from Assignment assignment where assignment.status = :status and assignment.archivedAt is null
                and assignment.classId in :classIds and exists (
                select 1 from Enrollment enrollment where enrollment.classId = assignment.classId and enrollment.userId = :userId)
            order by assignment.id
            """)
    List<Assignment> lockActiveForLearner(String userId, AssignmentStatus status, List<String> classIds);

    @Query("select assignment from Assignment assignment join Enrollment enrollment on enrollment.classId = assignment.classId where enrollment.userId = :userId and assignment.id = :id and assignment.status = :status and assignment.archivedAt is null and exists (select 1 from Classroom classroom where classroom.id = assignment.classId and classroom.archivedAt is null)")
    Optional<Assignment> findActiveForLearner(String id, String userId, AssignmentStatus status);
}
