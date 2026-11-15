package edu.algoventure.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.QuizAttempt;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, String> {
    List<QuizAttempt> findAllByQuizIdInAndUserId(List<String> quizIds, String userId);

    boolean existsByUserIdAndQuizId(String userId, String quizId);

    Optional<QuizAttempt> findByUserIdAndClientId(String userId, String clientId);

    List<QuizAttempt> findAllByUserIdAndQuizIdOrderBySubmittedAtDescIdDesc(String userId, String quizId);

    @Query("""
            select quiz.classId as classId, attempt.userId as userId, max(attempt.score) as score
            from QuizAttempt attempt join Quiz quiz on quiz.id = attempt.quizId
            where quiz.classId in :classIds and attempt.userId in :userIds
            group by quiz.classId, attempt.userId, attempt.quizId
            """)
    List<BestScore> findBestScores(List<String> classIds, List<String> userIds);

    interface BestScore {
        String getClassId();

        String getUserId();

        int getScore();
    }
}
