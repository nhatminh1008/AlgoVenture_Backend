package edu.algoventure.repository;

import edu.algoventure.model.LessonCompletion;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LessonCompletionRepository extends JpaRepository<LessonCompletion, String> {
  List<LessonCompletion> findAllByUserIdOrderByLessonIdAscStageAsc(String userId);
  boolean existsByUserIdAndLessonIdAndStage(String userId, String lessonId, int stage);
  boolean existsByUserIdAndLessonId(String userId, String lessonId);

  @Query("""
      select completion.userId as userId,
          case when completion.lessonId like 'linked-%' then max(completion.completedAt)
               else min(completion.completedAt) end as completedAt
      from LessonCompletion completion
      where completion.userId in :userIds
        and (completion.lessonId not like 'linked-%' or completion.stage in (1, 2, 3))
      group by completion.userId, completion.lessonId
      having completion.lessonId not like 'linked-%' or count(distinct completion.stage) = 3
      """)
  List<LeaderboardCompletion> findLeaderboardCompletions(List<String> userIds);

  interface LeaderboardCompletion {
    String getUserId();
    Instant getCompletedAt();
  }
}
