package edu.algoventure.repository;

import edu.algoventure.enums.AssignmentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Assignment;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssignmentRepository extends JpaRepository<Assignment, String> {
  List<Assignment> findAllByClassId(String classId);

  interface OpenLesson {
    String getLesson();
    String getAssignmentId();
    java.time.LocalDate getDue();
    java.time.LocalTime getDueTime();
  }

  @Query("""
      select item.algorithmId as lesson, a.id as assignmentId, a.due as due, a.dueTime as dueTime
      from Assignment a join a.assignmentTemplate.algorithms item join Classroom c on c.id = a.classId
      where a.status = edu.algoventure.enums.AssignmentStatus.ACTIVE and a.archivedAt is null
        and c.archivedAt is null and (a.due is null or a.due >= :today)
      """)
  List<OpenLesson> openLessons(java.time.LocalDate today);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Assignment> findByIdAndClassId(String id, String classId);

  @EntityGraph(attributePaths = {"assignmentTemplate", "recipientUserIds"})
  @Query("""
      select assignment from Assignment assignment
      where assignment.classId in :classIds order by assignment.assignmentTemplate.title, assignment.id
      """)
  List<Assignment> findClassAssignments(List<String> classIds);

  @Query("""
      select assignment from Assignment assignment join fetch assignment.assignmentTemplate
      where assignment.classId = :classId and assignment.status <> edu.algoventure.enums.AssignmentStatus.DRAFT
        and :userId member of assignment.recipientUserIds
        and (:activeOnly = false or (assignment.status = edu.algoventure.enums.AssignmentStatus.ACTIVE
             and assignment.archivedAt is null))
      order by assignment.assignmentTemplate.title, assignment.id
      """)
  List<Assignment> findStudentAssignments(String classId, String userId, boolean activeOnly);

  @Query("""
      select assignment from Assignment assignment join fetch assignment.assignmentTemplate
      where assignment.id = :id and assignment.status <> edu.algoventure.enums.AssignmentStatus.DRAFT
        and :userId member of assignment.recipientUserIds
      """)
  Optional<Assignment> findForRecipient(String id, String userId);

  @Query("""
      select assignment from Assignment assignment join fetch assignment.assignmentTemplate
      where assignment.id = :id and assignment.classId = :classId
        and assignment.status <> edu.algoventure.enums.AssignmentStatus.DRAFT
        and :userId member of assignment.recipientUserIds
      """)
  Optional<Assignment> findStudentAssignment(String id, String classId, String userId);

  @Query("""
      select assignment from Assignment assignment join fetch assignment.assignmentTemplate
      where assignment.id = :id and assignment.classId = :classId
        and assignment.status <> edu.algoventure.enums.AssignmentStatus.DRAFT
      """)
  Optional<Assignment> findReportAssignment(String id, String classId);

  boolean existsByClassId(String classId);
  boolean existsByAssignmentTemplate_IdAndStatusAndArchivedAtIsNull(String assignmentTemplateId, AssignmentStatus status);

  Optional<Assignment> findByDeliveryRequestId(UUID deliveryRequestId);

  @Query("""
      select distinct recipient from Assignment assignment join assignment.recipientUserIds recipient
      where assignment.classId = :classId and assignment.assignmentTemplate.id = :templateId
        and assignment.status <> edu.algoventure.enums.AssignmentStatus.DRAFT
      """)
  Set<String> findDeliveredRecipientIds(String classId, String templateId);

  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("""
      select assignment from Assignment assignment where assignment.id = :id
          and :userId member of assignment.recipientUserIds and exists (
          select 1 from Enrollment enrollment where enrollment.classId = assignment.classId and enrollment.userId = :userId)
      """)
  Optional<Assignment> lockForSubmission(String id, String userId);

  @Query("select assignment from Assignment assignment join Enrollment enrollment on enrollment.classId = assignment.classId where enrollment.userId = :userId and :userId member of assignment.recipientUserIds and assignment.id = :id and assignment.status = :status and assignment.archivedAt is null and exists (select 1 from Classroom classroom where classroom.id = assignment.classId and classroom.archivedAt is null)")
  Optional<Assignment> findActiveForLearner(String id, String userId, AssignmentStatus status);
}
