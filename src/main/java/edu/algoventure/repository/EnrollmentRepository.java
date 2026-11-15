package edu.algoventure.repository;

import edu.algoventure.model.Enrollment;

import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EnrollmentRepository extends JpaRepository<Enrollment, String> {
    boolean existsByUserIdAndClassId(String userId, String classId);

    Optional<Enrollment> findByUserIdAndClassId(String userId, String classId);

    List<Enrollment> findAllByClassIdIn(List<String> classIds);

    boolean existsByClassIdAndUserId(String classId, String userId);

    boolean existsByUserId(String userId);

    List<Enrollment> findAllByUserIdOrderByClassId(String userId);
}
