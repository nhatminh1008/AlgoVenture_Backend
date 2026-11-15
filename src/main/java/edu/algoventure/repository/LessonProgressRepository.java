package edu.algoventure.repository;

import edu.algoventure.model.LessonProgress;
import edu.algoventure.model.LessonProgressId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LessonProgressRepository extends JpaRepository<LessonProgress, LessonProgressId> {
    List<LessonProgress> findAllByUserIdOrderByLessonId(String userId);
}
