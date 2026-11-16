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

    @Query("""
            select event.evaluation from LearningInteraction event join event.attempt attempt
            where event.userId = :userId and event.kind = 'move' and attempt.lessonId = 'bubble'
            order by attempt.receivedAt desc, attempt.clientAttemptId desc, event.sequenceNo desc
            """)
    List<String> findRecentBubbleEvaluations(String userId, Pageable page);

    @Query("""
            select event.evaluation from LearningInteraction event join event.attempt attempt
            where event.userId = :userId and event.kind in ('move', 'action') and attempt.lessonId = :lessonId
            order by attempt.receivedAt desc, attempt.clientAttemptId desc, event.sequenceNo desc
            """)
    List<String> findRecentEvaluations(String userId, String lessonId, Pageable page);
}
