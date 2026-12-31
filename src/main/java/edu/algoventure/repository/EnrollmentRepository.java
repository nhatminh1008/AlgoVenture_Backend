package edu.algoventure.repository;

import edu.algoventure.model.Enrollment;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EnrollmentRepository extends JpaRepository<Enrollment, String> {
    String REPORT_SEARCH = " and locate(:search, lower(collate(concat(a.name, ' ', a.email) as pg_unicode_fast))) > 0 ";

    boolean existsByUserIdAndClassId(String userId, String classId);

    Optional<Enrollment> findByUserIdAndClassId(String userId, String classId);

    @Query("""
            select e.userId from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
              and a.status = edu.algoventure.enums.UserStatus.ACTIVE
            """)
    java.util.Set<String> findLearnerIds(String classId);

    record RosterEntry(String id, String userId, String classId, String name, String email, edu.algoventure.enums.UserStatus status) {}

    @Query("""
            select e.id, e.userId, e.classId, a.name, a.email, a.status
            from Enrollment e join Account a on a.id = e.userId
            where e.classId in :classIds and a.role = edu.algoventure.enums.UserRole.LEARNER
            """)
    List<RosterEntry> findRoster(List<String> classIds);

    @Query("""
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and e.id = :enrollmentId and a.role = edu.algoventure.enums.UserRole.LEARNER
            """)
    Optional<ReportStudent> findReportStudent(String classId, String enrollmentId);

    @Query("""
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
            order by a.name, e.id
            """)
    List<ReportStudent> findClassRoster(String classId);

    @Query(value = """
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
              and exists (select 1 from Quiz quiz
                          where quiz.id = :quizId and quiz.classId = e.classId
                            and (quiz.recipientScoped = false or e.userId member of quiz.recipientUserIds))
            """ + REPORT_SEARCH + """
            order by a.name, e.id
            """, countQuery = """
            select count(e) from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
              and exists (select 1 from Quiz quiz
                          where quiz.id = :quizId and quiz.classId = e.classId
                            and (quiz.recipientScoped = false or e.userId member of quiz.recipientUserIds))
            """ + REPORT_SEARCH)
    Page<ReportStudent> findReportQuizRecipients(String classId, String quizId, String search, Pageable page);

    @Query(value = """
            select e.id as enrollmentId, e.userId as userId, a.name as name, a.email as email
            from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
              and exists (select 1 from Assignment assignment
                          where assignment.id = :assignmentId and assignment.classId = e.classId
                            and e.userId member of assignment.recipientUserIds)
            """ + REPORT_SEARCH + """
            order by a.name, e.id
            """, countQuery = """
            select count(e) from Enrollment e join Account a on a.id = e.userId
            where e.classId = :classId and a.role = edu.algoventure.enums.UserRole.LEARNER
              and exists (select 1 from Assignment assignment
                          where assignment.id = :assignmentId and assignment.classId = e.classId
                            and e.userId member of assignment.recipientUserIds)
            """ + REPORT_SEARCH)
    Page<ReportStudent> findReportAssignmentRecipients(String classId, String assignmentId, String search, Pageable page);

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
