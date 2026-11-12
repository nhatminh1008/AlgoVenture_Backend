package edu.algoventure.repository;

import edu.algoventure.enums.AssignmentStatus;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Assignment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AssignmentRepository extends JpaRepository<Assignment,String> {
  List<Assignment> findAllByClassIdAndStatus(String classId, AssignmentStatus status);
  List<Assignment> findAllByClassId(String classId);
  Optional<Assignment> findByIdAndClassId(String id, String classId);
  List<Assignment> findAllByClassIdInOrderByTitle(List<String> classIds);

  boolean existsByClassId(String classId);
  Optional<Assignment> findByIdAndStatus(String id, AssignmentStatus status);
  List<Assignment> findAllByClassIdAndStatusOrderByTitle(String classId, AssignmentStatus status);

  @Query("select assignment from Assignment assignment join Enrollment enrollment on enrollment.classId = assignment.classId where enrollment.userId = :userId and assignment.status = :status")
  List<Assignment> findActiveForLearner(String userId, AssignmentStatus status);

  @Query("select assignment from Assignment assignment join Enrollment enrollment on enrollment.classId = assignment.classId where enrollment.userId = :userId and assignment.id = :id and assignment.status = :status")
  Optional<Assignment> findActiveForLearner(String id, String userId, AssignmentStatus status);
}
