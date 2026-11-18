package edu.algoventure.repository;

import edu.algoventure.model.LearningInteraction;
import edu.algoventure.model.LearningInteractionId;

import java.util.List;
import org.springframework.data.domain.Page;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LearningInteractionRepository extends JpaRepository<LearningInteraction, LearningInteractionId> {
    List<LearningInteraction> findAllByUserIdAndClientAttemptIdOrderBySequenceNo(String userId, String clientAttemptId);

    Page<LearningInteraction> findAllByUserIdAndClientAttemptIdAndKindInOrderBySequenceNo(
            String userId, String clientAttemptId, List<String> kinds, Pageable page);

    boolean existsByUserIdAndClientAttemptIdAndKind(String userId, String clientAttemptId, String kind);

    List<LearningInteraction> findAllByUserIdInAndKind(List<String> userIds, String kind);

    // The simpleKT checkpoint includes minigame and supplementary first responses.
    // Apply eligibility before the cap so retries and invalid rows cannot crowd out history.
    // Older server-generated evaluations predate the serverVerified field.
    @Query(value = """
            select event.evaluation from learning_interactions event
            join learning_attempts attempt on attempt.user_id = event.user_id
                and attempt.client_attempt_id = event.client_attempt_id
            where event.user_id = :userId and event.kind = 'move' and attempt.lesson_id = 'bubble'
                and cast(attempt.metadata as jsonb)->>'engineVersion' = 'bubble-v1'
                and coalesce(nullif(cast(attempt.metadata as jsonb)->>'activity', ''), 'minigame') in ('minigame', 'supplementary')
                and cast(attempt.metadata as jsonb)->>'source' in ('map', 'classroom')
                and cast(event.evaluation as jsonb)->'firstResponse' = cast('true' as jsonb)
                and jsonb_typeof(cast(event.evaluation as jsonb)->'correct') = 'boolean'
                and cast(event.evaluation as jsonb)->>'kcId' = 'bubble.next_swap.v1'
                and coalesce(cast(event.evaluation as jsonb)->>'encodingVersion', 'bubble-board-v1') = 'bubble-board-v1'
                and (cast(event.evaluation as jsonb)->'serverVerified' is null
                    or cast(event.evaluation as jsonb)->'serverVerified' = cast('null' as jsonb)
                    or cast(event.evaluation as jsonb)->'serverVerified' = cast('true' as jsonb))
            order by attempt.received_at desc, attempt.client_attempt_id desc, event.sequence_no desc
            """, nativeQuery = true)
    List<String> findRecentBubbleEvaluations(String userId, Pageable page);

    // Filter eligible first responses before applying the history cap. Retries and
    // supplementary exercises must not displace the minigame training population.
    @Query(value = """
            select event.evaluation from learning_interactions event
            join learning_attempts attempt on attempt.user_id = event.user_id
                and attempt.client_attempt_id = event.client_attempt_id
            where event.user_id = :userId and event.kind = 'move' and attempt.lesson_id = 'bubble'
                and cast(attempt.metadata as jsonb)->>'engineVersion' = 'bubble-v1'
                and coalesce(nullif(cast(attempt.metadata as jsonb)->>'activity', ''), 'minigame') = 'minigame'
                and cast(attempt.metadata as jsonb)->>'source' in ('map', 'classroom')
                and cast(event.evaluation as jsonb)->'firstResponse' = cast('true' as jsonb)
                and jsonb_typeof(cast(event.evaluation as jsonb)->'correct') = 'boolean'
                and cast(event.evaluation as jsonb)->>'kcId' = 'bubble.next_swap.v1'
                and coalesce(cast(event.evaluation as jsonb)->>'encodingVersion', 'bubble-board-v1') = 'bubble-board-v1'
                and (cast(event.evaluation as jsonb)->'serverVerified' is null
                    or cast(event.evaluation as jsonb)->'serverVerified' = cast('null' as jsonb)
                    or cast(event.evaluation as jsonb)->'serverVerified' = cast('true' as jsonb))
            order by attempt.received_at desc, attempt.client_attempt_id desc, event.sequence_no desc
            """, nativeQuery = true)
    List<String> findRecentBubbleMinigameEvaluations(String userId, Pageable page);

    @Query(value = """
            select event.evaluation from learning_interactions event
            join learning_attempts attempt on attempt.user_id = event.user_id
                and attempt.client_attempt_id = event.client_attempt_id
            where event.user_id = :userId and event.kind in ('move', 'action') and attempt.lesson_id = :lessonId
                and cast(event.evaluation as jsonb)->'serverVerified' = cast('true' as jsonb)
                and cast(event.evaluation as jsonb)->'firstResponse' = cast('true' as jsonb)
                and jsonb_typeof(cast(event.evaluation as jsonb)->'correct') = 'boolean'
                and cast(event.evaluation as jsonb)->>'lessonId' = :lessonId
                and cast(event.evaluation as jsonb)->>'kcId' = concat(:lessonId, '.next_action.v1')
                and cast(event.evaluation as jsonb)->>'encodingVersion' = 'game-state-v1'
                and cast(event.evaluation as jsonb)->>'predictionTarget' = 'next_action'
                and cast(event.evaluation as jsonb)->>'questionId' ~ '^game-state-v1:[0-9a-f]{64}$'
            order by attempt.received_at desc, attempt.client_attempt_id desc, event.sequence_no desc
            """, nativeQuery = true)
    List<String> findRecentEvaluations(String userId, String lessonId, Pageable page);
}
