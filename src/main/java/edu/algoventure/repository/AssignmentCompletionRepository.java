package edu.algoventure.repository;

import edu.algoventure.model.AssignmentCompletion;
import edu.algoventure.model.AssignmentProgressId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignmentCompletionRepository extends JpaRepository<AssignmentCompletion, AssignmentProgressId> {
  List<AssignmentCompletion> findAllByAssignmentIdAndUserId(String assignmentId, String userId);
  List<AssignmentCompletion> findAllByAssignmentIdInAndUserId(List<String> assignmentIds, String userId);
  List<AssignmentCompletion> findAllByAssignmentIdInAndUserIdIn(List<String> assignmentIds, List<String> userIds);
}
