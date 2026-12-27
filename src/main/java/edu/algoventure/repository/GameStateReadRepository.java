package edu.algoventure.repository;

import edu.algoventure.model.Account;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Read after acquiring the account lock. The native JPA read also flushes pending completion writes. */
public interface GameStateReadRepository extends Repository<Account, String> {
    // Probe each source independently. Legacy progress, guest transfers, issued challenges and
    // practice history can all exist without a corresponding telemetry log or a version counter.
    @Query(value = """
            select u.display_name as "displayName", u.avatar, u.avatar_image as "avatarImage", u.joined,
                   g.trial_id as "trialId", g.completed_levels as "guestLevels",
                   (select revision from shared_cache_versions where domain='algorithms') as "rulesRevision",
                   array(select to_char(activity_date, 'YYYY-MM-DD') from learner_activity_days
                         where user_id=u.id order by activity_date) as "activityDates",
                   (select bubble_next_action_json from learning_attempts
                    where user_id=u.id and bubble_next_action_json is not null
                    order by received_at desc, client_attempt_id desc limit 1) as "bubbleNextAction",
                   exists (select 1 from accepted_attempts where user_id=u.id and assignment_id is null) as "practiceRecorded",
                   exists (select 1 from accepted_attempts where user_id=u.id and assignment_id is null
                           and receipt_recorded and lesson_id='bubble') as "bubbleReceipt",
                   exists (select 1 from accepted_attempts where user_id=u.id and assignment_id is null
                           and receipt_recorded and lesson_id in ('stack-mixed','queue-mixed')) as "mixedReceipt",
                   exists (select 1 from completion_records where user_id=u.id and assignment_id is null
                           and award_recorded) as "awardRecorded",
                   exists (select 1 from lesson_progress where user_id=u.id and lesson_id not like 'linked-%') as "progressRecorded",
                   exists (select 1 from learning_attempts where user_id=u.id) as "logRecorded",
                   exists (select 1 from game_stage_scores where user_id=u.id) as "scoreRecorded",
                   (exists (select 1 from game_map_courses where user_id=u.id)
                      or exists (select 1 from game_stage_scores where user_id=u.id
                                 and ranked and not terminal and stage in (1,2))) as "courseRecorded",
                   (exists (select 1 from game_challenges where user_id=u.id and lesson_id='selection'
                            and assignment_id is null)
                      or exists (select 1 from learning_attempts where user_id=u.id and lesson_id='selection'
                                 and jsonb_extract_path_text(cast(metadata as jsonb), 'source') = 'map'
                                 and jsonb_extract_path_text(cast(metadata as jsonb), 'mode') = 'play'
                                 and jsonb_extract_path_text(cast(metadata as jsonb), 'activity') is null)) as "selectionStarted"
              from app_users u left join guest_bubble_transfers g on g.user_id=u.id
             where u.id=:userId and u.game_id is not null
            """, nativeQuery = true)
    Optional<Overview> overview(String userId);

    interface Overview {
        String getDisplayName();
        String getAvatar();
        String getAvatarImage();
        Instant getJoined();
        UUID getTrialId();
        Integer getGuestLevels();
        Long getRulesRevision();
        String[] getActivityDates();
        String getBubbleNextAction();
        boolean isPracticeRecorded();
        boolean isBubbleReceipt();
        boolean isMixedReceipt();
        boolean isAwardRecorded();
        boolean isProgressRecorded();
        boolean isLogRecorded();
        boolean isScoreRecorded();
        boolean isCourseRecorded();
        boolean isSelectionStarted();
    }

    record Practice(String lessonId, Instant completedAt) {}

    @Query("""
            select a.lessonId, a.completedAt from AcceptedAttempt a
            where a.userId = :userId and a.assignmentId is null and a.practiceEventId is not null
            order by a.completedAt desc, a.practiceEventId desc
            """)
    List<Practice> recentPractice(String userId, Limit limit);

    // Linked progress comes from the three verified stage records in LessonCompletionSnapshot.
    @Query(value = """
            select lesson_id as "lessonId", highest_stage as "highestStage", status,
                   first_completed_at as "firstCompletedAt", last_completed_at as "lastCompletedAt"
            from lesson_progress where user_id=:userId and lesson_id not like 'linked-%'
            """, nativeQuery = true)
    List<Progress> progress(String userId);

    interface Progress {
        String getLessonId();
        int getHighestStage();
        String getStatus();
        Instant getFirstCompletedAt();
        Instant getLastCompletedAt();
    }
}
