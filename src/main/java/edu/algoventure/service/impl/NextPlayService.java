package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.Algorithm;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.MapCourseService;
import edu.algoventure.service.PortalService;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class NextPlayService {
    private static final String DEQUEUE = "queue-dequeue";
    private static final int RESPONSE_WINDOW = 8;
    private static final String RECENT_RESPONSES = """
            with recent as (
                select client_attempt_id, lesson_id, metadata::jsonb as context, received_at
                from learning_attempts
                where user_id = :user and metadata::jsonb->>'source' = 'map' and metadata::jsonb->>'assignmentId' is null
                order by received_at desc, client_attempt_id desc limit 12
            )
            select recent.lesson_id, recent.context->>'difficulty' as difficulty, recent.received_at,
                   coalesce((recent.context->>'stage')::int, 1) as stage,
                   case when decision.grade->>'opportunity' = '1' then recent.context->>'mapExerciseId' end as exercise,
                   decision.grade->>'questionId' as question, (decision.grade->>'correct')::boolean as correct
            from recent
            cross join lateral (
                select evaluation::jsonb as grade, sequence_no
                from learning_interactions
                where user_id = :user and client_attempt_id = recent.client_attempt_id and kind in ('action','move','swap')
                  and evaluation::jsonb @> '{"firstResponse":true,"serverVerified":true,"inputVerified":true}'
                  and jsonb_typeof(evaluation::jsonb->'correct') = 'boolean'
                order by sequence_no desc limit :window
            ) decision
            order by recent.received_at desc, recent.client_attempt_id desc, decision.sequence_no desc
            """;

    private final AccountService accounts;
    private final TopicEntryService map;
    private final MapCourseService courses;
    private final CompletionRecordRepository completions;
    private final AlgorithmRepository algorithms;
    private final MapDifficultyAccess difficulties;
    private final CompletionRecommendationService completionAdvice;
    private final BubbleNextActionService bubbleAdvice;
    private final CollectionPracticeService practice;
    private final GameFeatures features;
    private final MapExerciseCatalog exercises;
    private final PortalService portal;
    private final JdbcClient jdbc;

    public record Suggestion(String lessonId, int level, String reasonCode, String exerciseId, String modelVersion,
                             Double predictedCorrectness, List<CollectionPracticeService.Score> candidateScores,
                             BubbleNextActionResponse.Replay bubbleReplay) {}

    private record Decision(String lessonId, String difficulty, int stage, String exerciseId, Instant receivedAt,
                            String questionId, boolean correct) {
        int level() {
            return LessonConfiguration.hasCourseStageTimeLimits(lessonId) || lessonId.startsWith("linked-")
                    ? stage - 1 : GameDifficulty.fromValue(difficulty).ordinal();
        }
    }

    private record History(List<Decision> decisions) {
        Decision latest() { return decisions.getFirst(); }
        long mistakes() { return decisions.stream().filter(row -> !row.correct()).count(); }
        double errorRate() { return (double) mistakes() / decisions.size(); }
        boolean needsReview() { return decisions.size() >= 4 && mistakes() >= 2 && errorRate() >= 1.0 / 3; }
    }

    public Suggestion recommend(Authentication auth) {
        if (auth.getAuthorities().stream().noneMatch(role -> role.getAuthority().equals(UserRole.LEARNER.authority()))) return null;
        String user = accounts.idByEmail(auth.getName());
        var entries = map.entries(user, null);
        var published = algorithms.findCurrent(AlgorithmStatus.RETIRED).stream()
                .filter(lesson -> lesson.getStatus() == AlgorithmStatus.PUBLISHED)
                .collect(Collectors.toMap(Algorithm::getId, Function.identity()));
        var eligible = entries.unlockedLessons().stream().filter(published::containsKey).toList();
        if (eligible.isEmpty()) return null;

        var history = history(user, eligible);
        var observations = history.values().stream().flatMap(row -> row.decisions().stream())
                .sorted(Comparator.comparing(Decision::receivedAt).reversed())
                .limit(32).toList().reversed().stream()
                .map(row -> exercises.observation(row.lessonId(), row.level(), row.exerciseId(), row.correct() ? 1 : 0))
                .filter(Objects::nonNull).toList();
        String next = eligible.stream().filter(id -> !entries.passedLessons().contains(id)).findFirst().orElse(null);
        var weak = history.values().stream().filter(History::needsReview)
                .max(Comparator.comparingDouble(History::errorRate).thenComparing(row -> row.latest().receivedAt())
                        .thenComparing(row -> row.latest().lessonId()));
        if (weak.isPresent()) {
            var row = weak.get();
            var review = review(user, row, published.get(row.latest().lessonId()), entries, observations);
            if (review != null) return review;
        }
        if (next != null) {
            var dequeue = history.get(DEQUEUE);
            String reason = "bfs".equals(next) && dequeue != null && dequeue.decisions().size() >= 4
                    && !dequeue.needsReview() ? "queue_ready" : "route";
            return play(published.get(next), stageLevel(user, next, entries), reason, observations);
        }
        for (String lesson : eligible) {
            if (isStaged(lesson) && !entries.completedLessons().contains(lesson))
                return play(published.get(lesson), stageLevel(user, lesson, entries), "continue_stage", observations);
        }
        for (var offer : completionAdvice.pending(user)) {
            if (!eligible.contains(offer.lessonId())) continue;
            GameDifficulty level = GameDifficulty.fromValue(offer.recommendedDifficulty());
            if (!cleared(entries, offer.lessonId(), level) && difficulties.allows(user, published.get(offer.lessonId()), level))
                return play(published.get(offer.lessonId()), level.ordinal(), "increase_difficulty", observations);
        }
        for (String lesson : eligible) {
            if (!LessonConfiguration.DIFFICULTY_PRESETS.contains(lesson)) continue;
            for (GameDifficulty level : List.of(GameDifficulty.MEDIUM, GameDifficulty.HARD)) {
                if (!cleared(entries, lesson, level) && difficulties.allows(user, published.get(lesson), level))
                    return play(published.get(lesson), level.ordinal(), "increase_difficulty", observations);
            }
        }
        return null;
    }

    private Map<String, History> history(String user, List<String> eligible) {
        return jdbc.sql(RECENT_RESPONSES).param("user", user).param("window", RESPONSE_WINDOW)
                .query((rs, index) -> new Decision(rs.getString("lesson_id"), rs.getString("difficulty"),
                        rs.getInt("stage"), rs.getString("exercise"), rs.getTimestamp("received_at").toInstant(),
                        rs.getString("question"), rs.getBoolean("correct")))
                .list().stream().filter(row -> eligible.contains(row.lessonId()))
                .collect(Collectors.groupingBy(Decision::lessonId, LinkedHashMap::new,
                        Collectors.collectingAndThen(Collectors.toList(), rows -> new History(rows.stream().limit(RESPONSE_WINDOW).toList()))));
    }

    private Suggestion review(String user, History history, Algorithm lesson, TopicEntryService.Entries entries,
                              List<AdaptiveGateway.Observation> observations) {
        String id = lesson.getId();
        if (practice.supports(id)) {
            String kc = GameplayObservationEvaluator.kcId(id);
            var practiceHistory = history.decisions().reversed().stream()
                    .filter(row -> row.questionId() != null)
                    .map(row -> new AdaptiveGateway.Observation(row.questionId(), kc, row.correct() ? 1 : 0)).toList();
            var selected = practice.rank(id, practiceHistory);
            if (selected == null) return null;
            return new Suggestion(id, 0, DEQUEUE.equals(id) ? "review_dequeue" : "review_ai", selected.exerciseId(),
                    selected.modelVersion(), selected.predictedCorrectness(), selected.candidateScores(), null);
        }
        if ("bubble".equals(id) && features.enabled("practice") && features.enabled("adaptive")) {
            var saved = bubbleAdvice.latest(user);
            var replay = saved == null ? null : saved.replay();
            if (replay != null)
                return new Suggestion(id, GameDifficulty.fromValue(replay.difficulty()).ordinal(), "review_ai", replay.exerciseId(),
                        replay.modelVersion(), replay.predictedCorrectness(), List.of(), replay);
        }
        int level = stageLevel(user, id, entries);
        if (LessonConfiguration.DIFFICULTY_PRESETS.contains(id) && history.latest().difficulty() != null) {
            var last = GameDifficulty.fromValue(history.latest().difficulty());
            if (difficulties.allows(user, lesson, last)) level = last.ordinal();
        }
        return play(lesson, level, "review_history", observations);
    }

    private int stageLevel(String user, String lesson, TopicEntryService.Entries entries) {
        if (!isStaged(lesson) || entries.completedLessons().contains(lesson)) return 0;
        if (!lesson.startsWith("linked-")) return courses.stages(user).getOrDefault(lesson, 0);
        var wins = completions.findAllByUserIdOrderByLessonIdAscStageAsc(user).stream()
                .filter(row -> lesson.equals(row.getLessonId()) && row.getAssignmentId() == null && row.isAwardRecorded())
                .map(row -> row.getStage()).collect(Collectors.toSet());
        return !wins.contains(1) ? 0 : !wins.contains(2) ? 1 : 2;
    }

    private static boolean isStaged(String lesson) {
        return lesson.startsWith("linked-") || LessonConfiguration.hasCourseStageTimeLimits(lesson);
    }

    private static boolean cleared(TopicEntryService.Entries entries, String lesson, GameDifficulty difficulty) {
        return entries.passedDifficulties().getOrDefault(lesson, List.of()).contains(difficulty.value());
    }

    private Suggestion play(Algorithm lesson, int level, String reason,
                            List<AdaptiveGateway.Observation> observations) {
        String id = lesson.getId();
        if (!LessonConfiguration.hasCourseStageTimeLimits(id) || courses.supportsRecommendations(id)) {
            var config = LessonConfiguration.from(portal.decode(lesson.getConfig(), JsonNode.class));
            var selected = exercises.rank(id, level, config, observations);
            if (selected != null)
                return new Suggestion(id, level, "review_history".equals(reason) ? "review_ai" : reason,
                        selected.exerciseId(), selected.modelVersion(), selected.predictedCorrectness(), selected.candidateScores(), null);
        }
        return new Suggestion(id, level, reason, null, null, null, List.of(), null);
    }
}
