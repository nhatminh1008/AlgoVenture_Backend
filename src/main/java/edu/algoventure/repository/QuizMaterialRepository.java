package edu.algoventure.repository;

import edu.algoventure.model.QuizMaterial;
import edu.algoventure.model.QuizMaterialId;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface QuizMaterialRepository extends JpaRepository<QuizMaterial, QuizMaterialId> {
    List<QuizMaterial> findAllByQuizId(String quizId);

    @Modifying(flushAutomatically = true)
    @Query("delete from QuizMaterial link where link.quizId = :quizId")
    int deleteByQuizId(@Param("quizId") String quizId);

    List<QuizMaterial> findAllByQuizIdIn(List<String> quizIds);

    boolean existsByMaterialId(String materialId);
}
