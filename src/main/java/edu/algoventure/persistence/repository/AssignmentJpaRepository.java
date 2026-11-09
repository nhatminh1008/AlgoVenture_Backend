package edu.algoventure.persistence.repository;
import edu.algoventure.persistence.entity.AssignmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AssignmentJpaRepository extends JpaRepository<AssignmentEntity,String> {}
