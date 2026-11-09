package edu.algoventure.persistence.repository;
import edu.algoventure.persistence.entity.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface QuizMaterialJpaRepository extends JpaRepository<QuizMaterialEntity,QuizMaterialId> {
  @Modifying(flushAutomatically = true)
  @Query("delete from QuizMaterialEntity link where link.quizId = :quizId")
  int deleteByQuizId(@Param("quizId") String quizId);
}
