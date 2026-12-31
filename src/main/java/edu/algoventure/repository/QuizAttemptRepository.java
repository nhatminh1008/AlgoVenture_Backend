package edu.algoventure.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.QuizAttempt;

import java.util.List;
import java.time.Instant;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizAttemptRepository extends JpaRepository<QuizAttempt, String> {
    boolean existsByUserIdAndQuizId(String userId, String quizId);


    @Query(value="select * from quiz_recorded_attempts where user_id=:userId and client_id=:clientId", nativeQuery=true)
    Optional<QuizAttempt> findByUserIdAndClientId(String userId, String clientId);

    @Query(value="""
            select * from quiz_recorded_attempts where user_id=:userId and quiz_id=:quizId
            order by submitted_at desc,id desc
            """, nativeQuery=true)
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
            select user_id as "userId", quiz_id as "quizId", submissions, id as "attemptId", result,
                   latest_score as "latestScore", score as "bestScore", latest_submitted_at as "latestSubmittedAt",
                   latest_id as "latestId", latest_result as "latestResult"
              from (
                select user_id, quiz_id, id, result, score,
                       count(*) over (partition by user_id, quiz_id) as submissions,
                       first_value(score) over latest as latest_score,
                       first_value(id) over latest as latest_id,
                       first_value(result) over latest as latest_result,
                       first_value(submitted_at) over latest as latest_submitted_at,
                       dense_rank() over (partition by user_id, quiz_id order by score desc) as best_rank
                  from quiz_recorded_attempts a
                 where quiz_id in (:quizIds) and user_id in (:userIds)
                window latest as (partition by user_id, quiz_id order by submitted_at desc, id desc)
              ) ranked
             where best_rank = 1
            """, nativeQuery = true)
    List<QuizStatisticsRow> findStatistics(List<String> quizIds, List<String> userIds);

    // Start and end must refer to the same session. Union overlapping pauses so
    // concurrent class and platform maintenance is subtracted only once.
    String REPORT_ATTEMPTS = """
            select a.id,a.user_id as "userId",a.submitted_at as "submittedAt",a.score,a.result,
                   case when s.started_at <= a.submitted_at then cast(extract(epoch from
                       a.submitted_at - s.started_at - coalesce((
                           select sum(upper(span)-lower(span))
                           from (select unnest(range_agg(tstzrange(greatest(p.started_at,s.started_at),
                               least(p.ended_at,a.submitted_at),'[)'))) span
                               from classroom_pauses p
                               where p.scope in ('platform','class:' || quiz.class_id)
                                 and p.started_at < a.submitted_at and (p.ended_at is null or p.ended_at > s.started_at)
                           ) pauses
                       ),interval '0')) as double precision) end as "durationSeconds"
              from quiz_recorded_attempts a
              join quizzes quiz on quiz.id=a.quiz_id
              left join quiz_sessions s on s.id=a.client_id and s.quiz_id=a.quiz_id
                  and s.user_id=a.user_id and s.ended_at=a.submitted_at
            """;

    @Query(value=REPORT_ATTEMPTS + """
            where a.quiz_id=:quizId and a.user_id=:userId order by a.submitted_at desc,a.id desc
            """, countQuery="select count(*) from quiz_recorded_attempts where quiz_id=:quizId and user_id=:userId",
            nativeQuery=true)
    Page<AttemptHeader> findAttemptHeaders(String quizId, String userId, Pageable page);

    @Query(value=REPORT_ATTEMPTS + " where a.id=:id and a.quiz_id=:quizId and a.user_id=:userId", nativeQuery=true)
    Optional<AttemptHeader> findByIdAndQuizIdAndUserId(String id, String quizId, String userId);

    @Query(value = REPORT_ATTEMPTS + """
              join enrollments enrollment on enrollment.class_id=quiz.class_id and enrollment.user_id=a.user_id
              join app_users account on account.id = enrollment.user_id
             where a.quiz_id=:quizId and enrollment.class_id = :classId and account.role = :learnerRole
               and (not quiz.recipient_scoped or exists (select 1 from quiz_recipients recipient
                       where recipient.quiz_id = quiz.id and recipient.user_id = enrollment.user_id))
            """, nativeQuery = true)
    List<AttemptHeader> findClassAttempts(String classId, String quizId, int learnerRole);

    interface QuizStatisticsRow {
        String getUserId();
        String getQuizId();
        long getSubmissions();
        int getLatestScore();
        String getLatestId();
        String getLatestResult();
        int getBestScore();
        java.time.Instant getLatestSubmittedAt();
        String getAttemptId();
        String getResult();
    }

    interface AttemptHeader {
        String getId();
        String getUserId();
        Double getDurationSeconds();
        Instant getSubmittedAt();
        int getScore();
        String getResult();
    }
}
