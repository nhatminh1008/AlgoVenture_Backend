package edu.algoventure.repository;

import jakarta.persistence.LockModeType;

import java.time.OffsetDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Classroom;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ClassroomRepository extends JpaRepository<Classroom, String> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select classroom from Classroom classroom where classroom.id = :id")
  Optional<Classroom> lockForUpdate(String id);

  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select classroom from Classroom classroom where classroom.id = :id")
  Optional<Classroom> lockForUse(String id);

  @Query("""
      select classroom from Classroom classroom where exists (
          select 1 from Assignment assignment where assignment.classId = classroom.id and assignment.id = :assignmentId)
      """)
  @Lock(LockModeType.PESSIMISTIC_READ)
  Optional<Classroom> lockForAssignment(String assignmentId);

  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("""
      select classroom from Classroom classroom where exists (
          select 1 from Assignment assignment where assignment.classId = classroom.id and assignment.id = :assignmentId)
        and exists (
          select 1 from Enrollment enrollment where enrollment.classId = classroom.id and enrollment.userId = :userId)
      """)
  Optional<Classroom> lockForAssignment(String assignmentId, String userId);

  @Query("""
      select classroom from Classroom classroom where exists (
          select 1 from Quiz quiz where quiz.classId = classroom.id and quiz.id = :quizId)
      """)
  @Lock(LockModeType.PESSIMISTIC_READ)
  Optional<Classroom> lockForQuiz(String quizId);

  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("""
      select classroom from Classroom classroom where exists (
          select 1 from Quiz quiz where quiz.classId = classroom.id and quiz.id = :quizId)
        and exists (
          select 1 from Enrollment enrollment where enrollment.classId = classroom.id and enrollment.userId = :userId)
      """)
  Optional<Classroom> lockForQuiz(String quizId, String userId);

  Optional<Classroom> findByIdAndInstructorId(String id, String instructorId);

  List<Classroom> findAllByInstructorIdOrderByCreatedAt(String instructorId);

  boolean existsByInstructorId(String instructorId);

  @Query("""
      select c from Classroom c join Enrollment e on e.classId = c.id
      where e.userId = :learnerId order by c.name, c.id
      """)
  List<Classroom> enrolledClasses(String learnerId);

  List<Classroom> findAllByOrderByCreatedAtDesc();

  @Query(value = """
      select c as classroom, teacher.name as instructorName
      from Classroom c left join Account teacher on teacher.id = c.instructorId
      order by c.createdAt desc, c.id
      """, countQuery = "select count(c) from Classroom c")
  Page<AdminClass> findAdminClasses(Pageable page);

  interface AdminClass {
    Classroom getClassroom();
    String getInstructorName();
  }

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Classroom> findFirstByIdAndInstructorId(String id, String instructorId);

  String LEARNER_CLASSES = """
      select classroom.id as id, classroom.name as title, teacher.name as instructorName,
          enrollment.joinedAt as joinedAt, classroom.archivedAt as archivedAt, classroom.lockedAt as lockedAt
      from Classroom classroom join Account teacher on teacher.id = classroom.instructorId
      join Enrollment enrollment on enrollment.classId = classroom.id
      where enrollment.userId = :userId
      """;

  @Query(LEARNER_CLASSES + "order by classroom.id")
  List<LearnerClass> findLearnerClasses(String userId);

  @Query(LEARNER_CLASSES + "and classroom.id = :classId")
  Optional<LearnerClass> findLearnerClass(String userId, String classId);

  interface LearnerClass {
    String getId();

    String getTitle();

    String getInstructorName();

    OffsetDateTime getJoinedAt();

    OffsetDateTime getLockedAt();

    OffsetDateTime getArchivedAt();
  }
}
