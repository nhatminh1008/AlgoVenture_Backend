package edu.algoventure.service;

import edu.algoventure.domain.game.AchievementCatalog;
import edu.algoventure.service.impl.TopicEntryService;
import edu.algoventure.cache.VersionedCache;
import org.springframework.transaction.annotation.Transactional;
import edu.algoventure.domain.game.AchievementCatalog.Definition;
import edu.algoventure.dto.response.AchievementRuleResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.PlayerAchievement;
import edu.algoventure.exception.ResourceNotFoundException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AchievementService {
    private static final String SELECT_AWARDS = """
            select a.achievement_id, a.awarded_at, a.client_attempt_id
            from player_achievements a
            join achievement_availability c on c.achievement_id = a.achievement_id
            where a.user_id = ?
            """;

    private final JdbcTemplate jdbc;
    private final CatalogService catalog;
    private final TopicEntryService entries;
    private final AuditService audit;
    private final VersionedCache cache;

    @Transactional(readOnly=true)
    public Map<String, Boolean> availability() {
        return cache.map("achievements","availability",Boolean.class, () -> jdbc.query("select achievement_id, enabled from achievement_availability", rows -> {
            var states = new HashMap<String, Boolean>();
            while (rows.next()) states.put(rows.getString("achievement_id"), rows.getBoolean("enabled"));
            return Map.copyOf(states);
        }));
    }

    public List<AchievementRuleResponse> rules() {
        var states = availability();
        return AchievementCatalog.DEFINITIONS.stream()
                .map(definition -> status(definition, Boolean.TRUE.equals(states.get(definition.id())))).toList();
    }

    @Transactional
    public AchievementRuleResponse setEnabled(String id, String actor, boolean enabled) {
        var definition = AchievementCatalog.BY_ID.get(id);
        if (definition == null) throw new ResourceNotFoundException();
        int changed = jdbc.update("""
                update achievement_availability set enabled = ?, updated_by = ?
                where achievement_id = ? and enabled <> ?
                """, enabled, actor, id, enabled);
        if (changed != 0)
            audit.logConfiguration(actor, "achievement.configure", id, List.of("enabled=" + !enabled + ">" + enabled));
        else if (!Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from achievement_availability where achievement_id = ?)", Boolean.class, id)))
            throw new ResourceNotFoundException();
        return status(definition, enabled);
    }

    public void award(String user, GameStateResponse state, String attempt) {
        var completed = new HashSet<String>();
        state.getCompleted().forEach((id, done) -> { if (Boolean.TRUE.equals(done)) completed.add(id); });
        var published = entries.publishedLessonIds();
        var topicIds = new HashSet<String>();
        var mapLessons = new HashSet<String>();
        for (var topic : catalog.topics()) {
            var lessons = StreamSupport.stream(topic.path("lessons").spliterator(), false)
                    .map(lesson -> lesson.path(0).asText()).toList();
            mapLessons.addAll(lessons);
            var visible = lessons.stream().filter(published::contains).toList();
            if (!visible.isEmpty() && completed.containsAll(visible)) topicIds.add(topic.path("id").asText());
        }
        // Count previously completed map lessons toward numeric milestones even when temporarily hidden.
        long lessonsDone = mapLessons.stream().filter(completed::contains).count();
        mapLessons.retainAll(published);
        int streak = longestStreak(state.getProfile().getPracticeDays());
        var evidence = serverEvidence(user);
        var eligible = new ArrayList<String>();
        for (var definition : AchievementCatalog.DEFINITIONS) {
            boolean met = switch (definition.metric()) {
                case ACCOUNT -> true;
                case LESSONS -> lessonsDone >= definition.target();
                case TOPICS -> topicIds.size() >= definition.target();
                case TOPIC -> topicIds.contains(definition.key());
                case TRACK -> completed.containsAll(AchievementCatalog.TRACKS.get(definition.key()));
                case MAP -> !mapLessons.isEmpty() && completed.containsAll(mapLessons);
                case STREAK -> streak >= definition.target();
                case ENROLLED -> evidence.enrolled();
                case ASSIGNMENTS, THREE_STARS -> earnedByAssignment(definition, evidence);
                case QUIZZES -> evidence.quiz();
                case PERFECT_QUIZ -> evidence.perfectQuiz();
                case EXTRA_PRACTICE -> evidence.extraPractice();
                case LOCAL_SANDBOX -> false;
            };
            if (met) eligible.add(definition.id());
        }
        grant(user, attempt, eligible);
    }

    public void joinedClassroom(String user) {
        grant(user, null, List.of("class-join"));
    }

    private static boolean earnedByAssignment(Definition definition, Evidence evidence) {
        return switch (definition.metric()) {
            case ASSIGNMENTS -> evidence.assignments() >= definition.target();
            case THREE_STARS -> evidence.threeStars();
            default -> false;
        };
    }

    // The full classroom proof can commit before Unity requests a profile. Attribute the
    // applicable awards to that attempt even if the subsequent receipt request never arrives.
    public void completedAssignment(String user, String attempt) {
        var evidence = serverEvidence(user);
        var eligible = AchievementCatalog.DEFINITIONS.stream()
                .filter(rule -> earnedByAssignment(rule, evidence)).map(Definition::id).toList();
        grant(user, attempt, eligible);
    }

    public void submittedQuiz(String user, boolean perfect) {
        grant(user, null, perfect ? List.of("quiz-first", "quiz-perfect") : List.of("quiz-first"));
    }

    private void grant(String user, String attempt, List<String> eligible) {
        if (eligible.isEmpty()) return;
        var parameters = new ArrayList<Object>();
        parameters.add(user);
        parameters.add(attempt);
        parameters.addAll(eligible);
        parameters.add(user);
        // Lock enablement rows in a consistent order while creating awards.
        jdbc.update("""
                insert into player_achievements(user_id, achievement_id, client_attempt_id)
                select ?, c.achievement_id, ? from achievement_availability c
                where c.achievement_id in (%s) and c.enabled
                  and not exists (select 1 from player_achievements a
                      where a.user_id = ? and a.achievement_id = c.achievement_id)
                order by c.achievement_id for share of c
                on conflict (user_id, achievement_id) do nothing
                """.formatted(String.join(", ", Collections.nCopies(eligible.size(), "?"))), parameters.toArray());
    }

    private Evidence serverEvidence(String user) {
        return jdbc.queryForObject("""
                with learner(id) as (values (cast(? as varchar)))
                select exists (select 1 from enrollments e where e.user_id = learner.id),
                    (select count(*) from (
                        select distinct r.assignment_id from completion_records r
                        where r.user_id = learner.id and r.assignment_id is not null
                    ) practiced join assignments delivery on delivery.id = practiced.assignment_id
                    where exists (
                        select 1 from assignment_template_algorithms l where l.assignment_template_id = delivery.assignment_template_id
                    ) and not exists (
                        select 1 from assignment_template_algorithms l
                        where l.assignment_template_id = delivery.assignment_template_id and not exists (
                            select 1 from completion_records r
                            where r.user_id = learner.id and r.assignment_id = delivery.id
                              and r.lesson_id = l.algorithm_id and (r.progress_recorded or r.award_recorded)
                        )
                    )),
                    exists (select 1 from quiz_attempts q where q.user_id = learner.id),
                    exists (select 1 from quiz_attempts q where q.user_id = learner.id
                        and q.result::jsonb->'total' > '0'::jsonb
                        and q.result::jsonb->'total' = q.result::jsonb->'correctCount'),
                    (exists (select 1 from game_stage_scores s where s.user_id = learner.id and s.stars = 3)
                        or exists (select 1 from accepted_attempts r where r.user_id = learner.id and r.stars = 3)),
                    exists (select 1 from learning_attempts a where a.user_id = learner.id and a.lesson_id = 'bubble'
                        and a.status = 'completed' and a.metadata::jsonb->>'activity' = 'supplementary')
                from learner
                """, (row, n) -> new Evidence(row.getBoolean(1), row.getLong(2), row.getBoolean(3),
                row.getBoolean(4), row.getBoolean(5), row.getBoolean(6)), user);
    }

    private static int longestStreak(List<String> days) {
        LocalDate previous = null;
        int run = 0, longest = 0;
        for (String date : days) {
            LocalDate current = LocalDate.parse(date);
            if (current.equals(previous)) continue;
            run = previous != null && current.equals(previous.plusDays(1)) ? run + 1 : 1;
            longest = Math.max(longest, run);
            previous = current;
        }
        return longest;
    }

    public List<PlayerAchievement> forPlayer(String user) {
        return jdbc.query(SELECT_AWARDS + " order by a.awarded_at desc, a.achievement_id", AchievementService::achievement, user);
    }

    public record CompletionAwards(List<PlayerAchievement> all, List<PlayerAchievement> forAttempt) {}

    public CompletionAwards forCompletion(String user, String attempt) {
        // Both views come from one snapshot. The attempt subset keeps its original
        // database ordering by achievement_id, independent of the award date.
        return jdbc.query(SELECT_AWARDS + " order by a.achievement_id", rows -> {
            var all = new ArrayList<PlayerAchievement>();
            var current = new ArrayList<PlayerAchievement>();
            while (rows.next()) {
                var badge = achievement(rows, all.size());
                all.add(badge);
                if (attempt.equals(rows.getString("client_attempt_id"))) current.add(badge);
            }
            // Stable sorting retains the database's id collation for ties.
            all.sort(Comparator.comparing(PlayerAchievement::awardedAt).reversed());
            return new CompletionAwards(all, current);
        }, user);
    }

    public List<PlayerAchievement> forAttempt(String user, String attempt) {
        return jdbc.query(SELECT_AWARDS + " and a.client_attempt_id = ? order by a.achievement_id",
                AchievementService::achievement, user, attempt);
    }

    private static PlayerAchievement achievement(ResultSet row, int n) throws SQLException {
        Definition definition = AchievementCatalog.BY_ID.get(row.getString("achievement_id"));
        return new PlayerAchievement(definition.id(), definition.name(), definition.description(), definition.id(),
                row.getObject("awarded_at", OffsetDateTime.class));
    }

    private static AchievementRuleResponse status(Definition definition, boolean enabled) {
        return new AchievementRuleResponse(definition.id(), definition.name(), definition.description(), definition.id(),
                definition.group(), definition.englishName(), definition.englishDescription(), enabled);
    }

    private record Evidence(boolean enrolled, long assignments, boolean quiz, boolean perfectQuiz,
                            boolean threeStars, boolean extraPractice) {}
}
