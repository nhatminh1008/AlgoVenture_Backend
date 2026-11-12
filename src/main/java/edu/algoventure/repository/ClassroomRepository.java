package edu.algoventure.repository;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import edu.algoventure.model.Classroom;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface ClassroomRepository extends JpaRepository<Classroom,String> {
  Optional<Classroom> findByInviteCode(String inviteCode);
  Optional<Classroom> findByIdAndInstructorId(String id, String instructorId);
  List<Classroom> findAllByInstructorIdOrderByCreatedAt(String instructorId);

  boolean existsByInstructorId(String instructorId);
  List<Classroom> findAllByOrderByCreatedAtDesc();

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Classroom> findFirstByIdAndInstructorId(String id, String instructorId);

  @Query("""
      select classroom.id as id, classroom.name as title, teacher.name as instructorName,
          classroom.createdAt as createdAt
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
  }
}
