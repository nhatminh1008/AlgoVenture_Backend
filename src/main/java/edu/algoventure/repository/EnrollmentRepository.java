package edu.algoventure.repository;

import edu.algoventure.model.Enrollment;

import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EnrollmentRepository extends JpaRepository<Enrollment, String> {
    boolean existsByUserIdAndClassId(String userId, String classId);

    Optional<Enrollment> findByUserIdAndClassId(String userId, String classId);

    @Query("select enrollment from Enrollment enrollment join Account account on account.id = enrollment.userId where enrollment.classId in :classIds and account.role = edu.algoventure.enums.UserRole.LEARNER")
    List<Enrollment> findLearnerEnrollmentsByClassIdIn(List<String> classIds);

    @Query("select count(enrollment) from Enrollment enrollment join Account account on account.id = enrollment.userId where account.role = edu.algoventure.enums.UserRole.LEARNER")
    long countLearnerEnrollments();

    boolean existsByClassIdAndUserId(String classId, String userId);

    boolean existsByUserId(String userId);

    List<Enrollment> findAllByUserIdOrderByClassId(String userId);
}
