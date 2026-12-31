package edu.algoventure.repository;

import edu.algoventure.domain.ClassroomDeadline;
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
  }

  // A published delivery without recipients is open until its common deadline.
  // Otherwise require at least one current recipient with access to this lesson.
  @Query(value = """
      select distinct item.algorithm_id as lesson, a.id as "assignmentId"
        from assignments a
        join assignment_template_algorithms item on item.assignment_template_id=a.assignment_template_id
        join classrooms c on c.id=a.class_id
        join classroom_work w on w.assignment_id=a.id
        left join assignment_recipients p on p.assignment_id=a.id
        left join enrollments e on e.class_id=c.id and e.user_id=p.user_id
        left join classroom_rights r on r.work_id=w.id and r.user_id=p.user_id
       where a.status='Active' and a.archived_at is null and w.canceled_at is null
         and c.archived_at is null and c.exported_at is null and c.locked_at is null
         and (p.user_id is null or e.user_id is not null)
         and r.end_reason is null and r.finished_at is null
         and (coalesce(r.stage_scope,w.stage_scope) is null
              or jsonb_array_length(coalesce(r.stage_scope,w.stage_scope)->item.algorithm_id)>0)
         and ((a.due is null and r.deadline is null) or
      """ + ClassroomDeadline.GAME_CUTOFF_SQL + " > :now)", nativeQuery = true)
  List<OpenLesson> openLessons(java.time.Instant now);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Assignment> findByIdAndClassId(String id, String classId);

  @EntityGraph(attributePaths = "assignmentTemplate")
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
