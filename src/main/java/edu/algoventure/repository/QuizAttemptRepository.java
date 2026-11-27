package edu.algoventure.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.QuizAttempt;

import java.util.List;
import java.time.OffsetDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, String> {
    boolean existsByUserIdAndQuizId(String userId, String quizId);


    Optional<QuizAttempt> findByUserIdAndClientId(String userId, String clientId);

    List<QuizAttempt> findAllByUserIdAndQuizIdOrderBySubmittedAtDescIdDesc(String userId, String quizId);

    @Query("""
            select quiz.classId as classId, attempt.userId as userId, attempt.quizId as quizId, max(attempt.score) as score
            from QuizAttempt attempt join Quiz quiz on quiz.id = attempt.quizId
            where quiz.classId in :classIds and attempt.userId in :userIds and quiz.status <> edu.algoventure.enums.QuizStatus.DRAFT
              and (quiz.recipientScoped = false or attempt.userId member of quiz.recipientUserIds)
            group by quiz.classId, attempt.userId, attempt.quizId
            """)
    List<BestScore> findBestScores(List<String> classIds, List<String> userIds);

    interface BestScore {
        String getClassId();

        String getUserId();

        String getQuizId();

        int getScore();
    }

    @Query(value = """
            select user_id as "userId", quiz_id as "quizId", submissions,
                   score as "latestScore", best_score as "bestScore", submitted_at as "latestSubmittedAt"
              from (
                select user_id, quiz_id, score, submitted_at,
                       count(*) over (partition by user_id, quiz_id) as submissions,
                       max(score) over (partition by user_id, quiz_id) as best_score,
                       row_number() over (partition by user_id, quiz_id order by submitted_at desc, id desc) as position
                  from quiz_attempts a
                 where quiz_id in (:quizIds) and user_id in (:userIds)
              ) ranked
             where position = 1
            """, nativeQuery = true)
    List<QuizStatisticsRow> findStatistics(List<String> quizIds, List<String> userIds);

    @Query("""
            select a.id as id, a.submittedAt as submittedAt, a.score as score from QuizAttempt a
            where a.quizId = :quizId and a.userId = :userId order by a.submittedAt desc, a.id desc
            """)
    Page<AttemptHeader> findAttemptHeaders(String quizId, String userId, Pageable page);

    Optional<QuizAttempt> findByIdAndQuizIdAndUserId(String id, String quizId, String userId);

    @Query(value = """
            select latest.*
              from enrollments enrollment join app_users account on account.id = enrollment.user_id
              join quizzes quiz on quiz.id = :quizId and quiz.class_id = enrollment.class_id
              cross join lateral (
                  select a.* from quiz_attempts a where a.user_id = enrollment.user_id and a.quiz_id = :quizId
                  order by a.submitted_at desc, a.id desc limit 1
              ) latest
             where enrollment.class_id = :classId and account.role = :learnerRole
               and (not quiz.recipient_scoped or exists (select 1 from quiz_recipients recipient
                       where recipient.quiz_id = quiz.id and recipient.user_id = enrollment.user_id))
            """, nativeQuery = true)
    List<QuizAttempt> findLatestClassAttempts(String classId, String quizId, int learnerRole);

    interface QuizStatisticsRow {
        String getUserId();
        String getQuizId();
        long getSubmissions();
        int getLatestScore();
        int getBestScore();
        java.time.Instant getLatestSubmittedAt();
    }

    interface AttemptHeader {
        String getId();
        OffsetDateTime getSubmittedAt();
        int getScore();
    }
}
