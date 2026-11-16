package edu.algoventure.repository;

import edu.algoventure.model.Enrollment;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EnrollmentRepository extends JpaRepository<Enrollment, String> {
    boolean existsByUserIdAndClassId(String userId, String classId);

    Optional<Enrollment> findByUserIdAndClassId(String userId, String classId);

    @Query("select enrollment from Enrollment enrollment join Account account on account.id = enrollment.userId where enrollment.classId in :classIds and account.role = edu.algoventure.enums.UserRole.LEARNER")
    List<Enrollment> findLearnerEnrollmentsByClassIdIn(List<String> classIds);

    @Query("""
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and e.id = :enrollmentId and a.role = edu.algoventure.enums.UserRole.LEARNER
            """)
    Optional<ReportStudent> findReportStudent(String classId, String enrollmentId);

    @Query(value = """
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
            order by a.name, e.id
            """, countQuery = """
            select count(e) from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
            """)
    Page<ReportStudent> findReportStudents(String classId, Pageable page);

    interface ReportStudent {
        String getEnrollmentId();
        String getUserId();
        String getName();
        String getEmail();
    }

    @Query("select count(enrollment) from Enrollment enrollment join Account account on account.id = enrollment.userId where account.role = edu.algoventure.enums.UserRole.LEARNER")
    long countLearnerEnrollments();

    boolean existsByUserId(String userId);
}
