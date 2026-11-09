package edu.algoventure.persistence.repository;
import edu.algoventure.persistence.entity.EnrollmentEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface EnrollmentJpaRepository extends JpaRepository<EnrollmentEntity,String> {
  boolean existsByUserIdAndClassId(String userId, String classId);
  Optional<EnrollmentEntity> findByUserIdAndClassId(String userId, String classId);
}
