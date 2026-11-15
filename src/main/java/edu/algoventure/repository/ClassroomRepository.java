package edu.algoventure.repository;

import jakarta.persistence.LockModeType;

import java.time.OffsetDateTime;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Classroom;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ClassroomRepository extends JpaRepository<Classroom, String> {
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Classroom> findByInviteCode(String inviteCode);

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

    @Query("""
            select classroom from Classroom classroom
            where classroom.archivedAt is null and exists (
                select 1 from Enrollment enrollment where enrollment.classId = classroom.id and enrollment.userId = :userId)
            order by classroom.id
            """)
    @Lock(LockModeType.PESSIMISTIC_READ)
    List<Classroom> lockActiveForLearner(String userId);

    Optional<Classroom> findByIdAndInstructorId(String id, String instructorId);

    List<Classroom> findAllByInstructorIdOrderByCreatedAt(String instructorId);

    boolean existsByInstructorId(String instructorId);

    List<Classroom> findAllByOrderByCreatedAtDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Classroom> findFirstByIdAndInstructorId(String id, String instructorId);

    @Query("""
            select classroom.id as id, classroom.name as title, teacher.name as instructorName,
                classroom.createdAt as createdAt, classroom.archivedAt as archivedAt
            from Classroom classroom join Account teacher on teacher.id = classroom.instructorId
            join Enrollment enrollment on enrollment.classId = classroom.id
            where enrollment.userId = :userId
            order by classroom.id
            """)
    List<LearnerClass> findLearnerClasses(String userId);

    interface LearnerClass {
        String getId();

        String getTitle();

        String getInstructorName();

        OffsetDateTime getCreatedAt();

        OffsetDateTime getArchivedAt();
    }
}
