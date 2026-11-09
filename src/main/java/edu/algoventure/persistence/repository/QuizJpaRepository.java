package edu.algoventure.persistence.repository;
import edu.algoventure.persistence.entity.QuizEntity;
import org.springframework.data.jpa.repository.JpaRepository;
public interface QuizJpaRepository extends JpaRepository<QuizEntity,String> {}
