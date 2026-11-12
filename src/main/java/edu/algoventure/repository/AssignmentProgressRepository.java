package edu.algoventure.repository;

import edu.algoventure.model.AssignmentProgress;
import edu.algoventure.model.AssignmentProgressId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignmentProgressRepository extends JpaRepository<AssignmentProgress, AssignmentProgressId> {
  List<AssignmentProgress> findAllByAssignmentIdAndUserIdAndStatus(String assignmentId, String userId, String status);

  List<AssignmentProgress> findAllByAssignmentIdInAndUserIdInAndStatus(
      List<String> assignmentIds, List<String> userIds, String status);
}
