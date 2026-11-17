package edu.algoventure.repository;

import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LearningAttemptRepository extends JpaRepository<LearningAttempt, LearningAttemptId> {
    String PRACTICE_ATTEMPT_FIELDS = """
            select client_attempt_id as id, lesson_id as "lessonId", received_at as "receivedAt", status,
                   coalesce(jsonb_extract_path_text(cast(metadata as jsonb), 'activity') = 'supplementary', false) as supplementary
            """;
    String PRACTICE_ATTEMPT_SCOPE = """
              from learning_attempts
             where user_id = :userId and lesson_id in (:lessonIds)
               and jsonb_extract_path_text(cast(metadata as jsonb), 'source') = 'classroom'
               and jsonb_extract_path_text(cast(metadata as jsonb), 'assignmentId') = :assignmentId
            """;

    List<LearningAttempt> findAllByUserIdInOrderByReceivedAt(List<String> userIds);

    @Query(value = """
        select * from learning_attempts
        where user_id = :userId and lesson_id = 'bubble' and status in ('completed', 'timed_out')
            and jsonb_extract_path_text(cast(metadata as jsonb), 'source') = 'map'
            and jsonb_extract_path_text(cast(metadata as jsonb), 'engineVersion') = 'bubble-v1'
            and jsonb_extract_path_text(cast(metadata as jsonb), 'activity') is null
        order by received_at desc, client_attempt_id desc
        """, nativeQuery = true)
    List<LearningAttempt> findFinishedMapBubbleAttempts(String userId, Pageable limit);

    @Query(value = """
        select exists (select 1 from learning_attempts
            where user_id = :userId and lesson_id = 'selection'
                and jsonb_extract_path_text(cast(metadata as jsonb), 'source') = 'map'
                and jsonb_extract_path_text(cast(metadata as jsonb), 'mode') = 'play'
                and jsonb_extract_path_text(cast(metadata as jsonb), 'activity') is null)
        """, nativeQuery = true)
    boolean hasStartedSelectionOnMap(String userId);

    @Query(value = PRACTICE_ATTEMPT_FIELDS + PRACTICE_ATTEMPT_SCOPE
            + " order by received_at desc, client_attempt_id desc",
            countQuery = "select count(*) " + PRACTICE_ATTEMPT_SCOPE, nativeQuery = true)
    Page<PracticeAttemptRow> findPracticeAttempts(String userId, String assignmentId, List<String> lessonIds, Pageable page);

    @Query(value = PRACTICE_ATTEMPT_FIELDS + PRACTICE_ATTEMPT_SCOPE + " and client_attempt_id = :attemptId",
            nativeQuery = true)
    Optional<PracticeAttemptRow> findPracticeAttempt(String userId, String assignmentId, List<String> lessonIds, String attemptId);

    interface PracticeAttemptRow {
        String getId();
        String getLessonId();
        Instant getReceivedAt();
        String getStatus();
        boolean isSupplementary();
    }

    @Query(value = """
            select attempt.user_id as "userId", attempt.lesson_id as "lessonId",
                   count(*) filter (where metadata.activity is distinct from 'supplementary') as "minigameAttempts",
                   count(*) filter (where metadata.activity = 'supplementary') as "supplementaryAttempts",
                   max(attempt.received_at) as "latestReceivedAt",
                   sum(observed.opportunities) as observations,
                   sum(observed.correct) as "correctFirstResponses"
              from learning_attempts attempt
              join enrollments enrollment on enrollment.user_id = attempt.user_id and enrollment.class_id = :classId
              cross join lateral jsonb_to_record(cast(attempt.metadata as jsonb))
                  as metadata(source text, "assignmentId" text, activity text, "engineVersion" text)
              join assignments assignment on assignment.id = metadata."assignmentId" and assignment.class_id = enrollment.class_id
              join assignment_recipients recipient on recipient.assignment_id = assignment.id and recipient.user_id = attempt.user_id
              cross join lateral (
                  select count(*) as opportunities,
                         count(*) filter (where jsonb_extract_path(cast(event.evaluation as jsonb), 'correct') = cast('true' as jsonb)) as correct
                    from learning_interactions event
                   where metadata."engineVersion" = 'bubble-v1' and attempt.lesson_id = 'bubble'
                     and event.user_id = attempt.user_id and event.client_attempt_id = attempt.client_attempt_id
                     and event.kind = 'move'
                     and jsonb_extract_path(cast(event.evaluation as jsonb), 'firstResponse') = cast('true' as jsonb)
              ) observed
             where metadata.source = 'classroom' and assignment.status <> 'Draft'
               and (cast(:assignmentId as varchar) is null or assignment.id = :assignmentId)
               and (cast(:userId as varchar) is null or attempt.user_id = :userId)
             group by attempt.user_id, attempt.lesson_id
             order by attempt.lesson_id
            """, nativeQuery = true)
    List<ClassroomPractice> findClassroomPractice(String classId, String assignmentId, String userId);

    interface ClassroomPractice {
        String getUserId();
        String getLessonId();
        int getMinigameAttempts();
        int getSupplementaryAttempts();
        Instant getLatestReceivedAt();
        int getObservations();
        int getCorrectFirstResponses();
    }
}
