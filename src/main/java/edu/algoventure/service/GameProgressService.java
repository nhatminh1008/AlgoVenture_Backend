package edu.algoventure.service;

import edu.algoventure.domain.game.LessonCompletionSnapshot;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class GameProgressService {
  private static final ZoneId ACTIVITY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  private final EntityManager entityManager;

  // Completion holds the account lock. Write both projections in one round trip, in the receipt transaction.
  // Linked stages are rebuilt from verified records, even when an old row has a higher, invalid stage.
  public void recordAcceptedAttempt(String userId, String lessonId, int stage, LessonCompletionSnapshot completion, Instant now) {
    var linked = lessonId.startsWith("linked-") ? completion.linkedProgress(lessonId) : null;
    var completedAt = linked != null ? linked.completedAt() : completion.isComplete(lessonId) ? now : null;
    entityManager.createNativeQuery("""
        with activity as (
          insert into learner_activity_days(user_id, activity_date, first_activity_at, last_activity_at)
          values (:userId, :day, :now, :now)
          on conflict (user_id, activity_date) do update set last_activity_at = excluded.last_activity_at
        )
        insert into lesson_progress as p(user_id, lesson_id, highest_stage, status, first_completed_at, last_completed_at)
        values (:userId, :lessonId, :stage, :status, :completedAt, :completedAt)
        on conflict (user_id, lesson_id) do update set
          highest_stage = case when :linked then excluded.highest_stage else greatest(p.highest_stage, excluded.highest_stage) end,
          status = case when :linked or p.status <> 'completed' then excluded.status else p.status end,
          first_completed_at = case when :linked then excluded.first_completed_at else coalesce(p.first_completed_at, excluded.first_completed_at) end,
          last_completed_at = case when :linked then excluded.last_completed_at else coalesce(excluded.last_completed_at, p.last_completed_at) end
        """)
        .setParameter("userId", userId).setParameter("day", LocalDate.ofInstant(now, ACTIVITY_ZONE)).setParameter("now", now)
        .setParameter("lessonId", lessonId).setParameter("linked", linked != null)
        .setParameter("stage", linked == null ? stage : linked.highestStage())
        .setParameter("status", completedAt == null ? "in_progress" : "completed")
        .setParameter("completedAt", completedAt).executeUpdate();
  }
}
