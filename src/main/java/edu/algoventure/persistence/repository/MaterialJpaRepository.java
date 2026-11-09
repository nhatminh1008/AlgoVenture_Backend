package edu.algoventure.persistence.repository;

import edu.algoventure.persistence.entity.MaterialEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MaterialJpaRepository extends JpaRepository<MaterialEntity, String> {
  Optional<MaterialEntity> findByIdAndClassId(String id, String classId);
}
