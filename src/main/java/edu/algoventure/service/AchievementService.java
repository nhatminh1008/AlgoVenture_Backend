package edu.algoventure.service;

import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.domain.game.OfficialLessonResult;
import edu.algoventure.dto.request.AchievementRuleRequest;
import edu.algoventure.dto.response.AchievementRuleResponse;
import edu.algoventure.dto.response.LessonAttemptScore;
import edu.algoventure.dto.response.PlayerAchievement;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.util.UUID;
import java.util.stream.StreamSupport;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AchievementService {
    private static final String SELECT_RULES = """
            select distinct on (rule_id) *
            from achievement_rule_versions
            """;
    private static final String SELECT_AWARDS = """
            select a.achievement_id, a.awarded_at, r.name, r.description, r.icon
            from player_achievements a
            left join achievement_rule_versions r on r.revision = a.revision
            where a.user_id = ?
            """;

    private static final Map<String, BuiltIn> BUILT_INS = Map.of(
            "first", new BuiltIn("Bước đầu tiên", "Vượt thử thách đầu tiên."),
            "region", new BuiltIn("Người chinh phục", "Hoàn thành tất cả bài học trong một chủ đề."),
            "streak", new BuiltIn("Bền bỉ", "Hoàn thành thử thách trong 3 ngày liên tiếp."),
            "all", new BuiltIn("Nhà khám phá", "Hoàn thành toàn bộ bài học trên bản đồ."));

    private final JdbcTemplate jdbc;
    private final CatalogService catalog;

    public List<AchievementRuleResponse> rules() {
        return jdbc.query(SELECT_RULES + " order by rule_id, revision desc", AchievementService::rule);
    }

    @Transactional
    public AchievementRuleResponse save(String id, String actor, AchievementRuleRequest request) {
        String lesson = request.lessonId() == null || request.lessonId().isBlank() ? null : request.lessonId();
        if (lesson != null && !catalog.isCurrent(lesson))
            throw ApplicationException.validationFailed("Bài học của thành tựu không hợp lệ.");
        boolean basedOnScore = request.minimumScore() != null || request.minimumStars() != null;
        if (lesson != null && request.minimumScore() != null && !OfficialLessonResult.hasPoints(lesson))
            throw ApplicationException.validationFailed("Bài học này không có điểm chính thức.");
        if (lesson != null && request.minimumStars() != null && !OfficialLessonResult.supports(lesson))
            throw ApplicationException.validationFailed("Bài học này không có sao chính thức.");
        if (request.round() != null && request.round() > 1 && (request.minimumScore() != null
                || lesson != null && !lesson.startsWith("linked-") && !MatrixTrace.supports(lesson)))
            throw ApplicationException.validationFailed("Bài học này không ghi nhận vòng đã chọn.");
        if (lesson == null && request.round() == null && !basedOnScore)
            throw ApplicationException.validationFailed("Hãy chọn ít nhất một điều kiện thành tựu.");

        String ruleId = id == null ? UUID.randomUUID().toString() : id;
        Long revision = jdbc.queryForObject("""
                update achievement_rule_clock set revision = revision + 1 where singleton returning revision
                """, Long.class);
        if (id != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from achievement_rule_versions where rule_id = ?)", Boolean.class, ruleId)))
            throw new ResourceNotFoundException();
        return jdbc.queryForObject("""
                insert into achievement_rule_versions
                    (revision, rule_id, name, description, icon, lesson_id, round_number, minimum_score,
                     minimum_stars, enabled, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning *
                """, AchievementService::rule, revision, ruleId, request.name().trim(), request.description().trim(),
                request.icon(), lesson, request.round(), request.minimumScore(), request.minimumStars(), request.enabled(), actor);
    }

    public void award(String user, String attempt, String lesson, int stage, String assignment, LessonAttemptScore score) {
        if (InsertionScoringConfigurations.LESSON.equals(lesson) && score == null) return;
        var revision = jdbc.query("""
                select achievement_revision from game_challenges
                where id = ? and user_id = ? and lesson_id = ? and assignment_id is not distinct from ?
                  and achievement_revision is not null
                  and (lesson_id <> 'bubble' or assignment_id is not null or difficulty <> 'medium')
                """, (row, n) -> row.getLong(1), attempt, user, lesson, assignment).stream().findFirst();
        if (revision.isEmpty() || revision.get() == 0) return;
        for (var rule : jdbc.query(SELECT_RULES + " where revision <= ? order by rule_id, revision desc",
                AchievementService::rule, revision.get())) {
            if (!rule.enabled() || rule.lessonId() != null && !lesson.equals(rule.lessonId())) continue;
            if (rule.round() != null && rule.round() != stage && !MatrixTrace.supports(lesson)) continue;
            if (rule.round() == null && lesson.startsWith("linked-") && stage != 3) continue;
            if (rule.minimumScore() != null && (score == null || score.score() == null || score.score() < rule.minimumScore())) continue;
            if (rule.minimumStars() != null && (score == null || score.stars() < rule.minimumStars())) continue;
            jdbc.update("""
                    insert into player_achievements(user_id, achievement_id, revision, client_attempt_id)
                    values (?, ?, ?, ?) on conflict (user_id, achievement_id) do nothing
                    """, user, rule.id(), rule.version(), attempt);
        }
    }

    public List<PlayerAchievement> forAttempt(String user, String attempt) {
        return jdbc.query(SELECT_AWARDS + " and a.client_attempt_id = ? order by a.achievement_id",
                AchievementService::achievement, user, attempt);
    }

    // Record legacy badges from the same authoritative progress and activity days shown by the game.
    public List<PlayerAchievement> synchronize(String user, Map<String, Boolean> completed, List<String> practiceDays) {
        var topics = StreamSupport.stream(catalog.topics().spliterator(), false)
                .map(node -> StreamSupport.stream(node.path("lessons").spliterator(), false)
                        .map(lesson -> lesson.path(0).asText()).toList()).filter(lessons -> !lessons.isEmpty()).toList();
        var earned = new ArrayList<String>();
        if (topics.stream().flatMap(List::stream).anyMatch(lesson -> Boolean.TRUE.equals(completed.get(lesson)))) earned.add("first");
        if (topics.stream().anyMatch(lessons -> lessons.stream().allMatch(lesson -> Boolean.TRUE.equals(completed.get(lesson))))) earned.add("region");
        if (!topics.isEmpty() && topics.stream().flatMap(List::stream).allMatch(lesson -> Boolean.TRUE.equals(completed.get(lesson)))) earned.add("all");
        if (hasThreeDayStreak(practiceDays)) earned.add("streak");
        for (String id : earned.stream().sorted().toList()) {
            jdbc.update("""
                    insert into player_achievements(user_id, achievement_id) values (?, ?)
                    on conflict (user_id, achievement_id) do nothing
                    """, user, id);
        }
        return jdbc.query(SELECT_AWARDS + " order by a.awarded_at desc, a.achievement_id",
                AchievementService::achievement, user);
    }

    private static boolean hasThreeDayStreak(List<String> days) {
        LocalDate previous = null;
        int streak = 0;
        for (String date : days) {
            LocalDate current = LocalDate.parse(date);
            streak = previous != null && current.equals(previous.plusDays(1)) ? streak + 1 : 1;
            if (streak == 3) return true;
            previous = current;
        }
        return false;
    }

    private static AchievementRuleResponse rule(ResultSet row, int n) throws SQLException {
        return new AchievementRuleResponse(row.getString("rule_id"), row.getLong("revision"), row.getString("name"),
                row.getString("description"), row.getString("icon"), row.getString("lesson_id"),
                row.getObject("round_number", Integer.class), row.getObject("minimum_score", Integer.class),
                row.getObject("minimum_stars", Integer.class), row.getBoolean("enabled"),
                row.getObject("published_at", OffsetDateTime.class));
    }

    private static PlayerAchievement achievement(ResultSet row, int n) throws SQLException {
        String id = row.getString("achievement_id");
        OffsetDateTime at = row.getObject("awarded_at", OffsetDateTime.class);
        var builtIn = BUILT_INS.get(id);
        return builtIn == null
                ? new PlayerAchievement(id, row.getString("name"), row.getString("description"), row.getString("icon"), at)
                : new PlayerAchievement(id, builtIn.name(), builtIn.description(), id, at);
    }

    private record BuiltIn(String name, String description) {}
}
