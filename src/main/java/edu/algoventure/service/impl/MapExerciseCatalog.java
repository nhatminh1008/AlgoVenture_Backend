package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.service.GameFeatures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

@Service
public class MapExerciseCatalog {
    public static final String ENCODING = "game-exercise-v1";

    private static final Set<String> LEGACY_LESSONS =
            Set.of("bubble", "stack-push", "stack-pop", "queue-enqueue", "queue-dequeue");

    private final TopicEntryService map;
    private final GameFeatures features;
    private final AdaptiveGateway ai;
    private final Map<String, Exercise> byId;

    private record Exercise(String id, String lessonId, int level, String questionId, JsonNode board) {
        AdaptiveGateway.Candidate candidate() {
            return new AdaptiveGateway.Candidate(id, questionId, GameplayObservationEvaluator.kcId(lessonId));
        }
    }

    public MapExerciseCatalog(TopicEntryService map, GameFeatures features, AdaptiveGateway ai, ObjectMapper json,
                              @Value("classpath:map-next-play.json") Resource catalog) throws IOException {
        this.map = map;
        this.features = features;
        this.ai = ai;
        try (var stream = catalog.getInputStream()) {
            byId = List.of(json.readValue(stream, Exercise[].class)).stream()
                    .collect(Collectors.toUnmodifiableMap(Exercise::id, Function.identity()));
        }
    }

    CollectionPracticeService.Selection rank(String lesson, int level, LessonConfiguration config,
                                            List<AdaptiveGateway.Observation> history) {
        if (history.isEmpty() || !features.enabled("practice") || !features.enabled("adaptive")) return null;
        var candidates = byId.values().stream()
                .filter(row -> row.lessonId().equals(lesson) && row.level() == level && matchesOrder(row, config))
                .sorted(Comparator.comparing(Exercise::id))
                .map(Exercise::candidate).toList();
        if (candidates.isEmpty()) return null;
        return CollectionPracticeService.select(ai.recommend(new AdaptiveGateway.Request(1,
                GameplayObservationEvaluator.TARGET, ENCODING, history, candidates, lesson)));
    }

    AdaptiveGateway.Observation observation(String lesson, int level, String exerciseId, int response) {
        if (exerciseId != null) {
            var row = byId.get(exerciseId);
            if (row != null && row.lessonId().equals(lesson) && row.level() == level)
                return new AdaptiveGateway.Observation(row.questionId(), GameplayObservationEvaluator.kcId(lesson), response);
        }
        if (!LEGACY_LESSONS.contains(lesson) && byId.values().stream().noneMatch(row -> row.lessonId().equals(lesson) && row.level() == level)) return null;
        return new AdaptiveGateway.Observation(historyQuestion(lesson, level), GameplayObservationEvaluator.kcId(lesson), response);
    }

    static String historyQuestion(String lesson, int level) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((lesson + ":" + level).getBytes(StandardCharsets.UTF_8));
            return ENCODING + ":" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    public static boolean isMapExercise(String id) {
        return id != null && id.startsWith("map-v1-");
    }

    public JsonNode require(String user, String lesson, int level, String assignment, String exerciseId,
                            LessonConfiguration config) {
        var row = byId.get(exerciseId);
        if (row == null || assignment != null || !row.lessonId().equals(lesson) || row.level() != level
                || !matchesOrder(row, config) || !map.canAccess(user, lesson))
            throw new ResourceNotFoundException();
        features.requireEnabled("practice");
        features.requireEnabled("adaptive");
        return row.board().deepCopy();
    }

    private static boolean matchesOrder(Exercise row, LessonConfiguration config) {
        if (!SortOrder.supports(row.lessonId())) return true;
        String policy = SortOrder.policy(config.sortOrder());
        return "random".equals(policy) || policy.equals(row.board().path("sortOrder").asText());
    }
}

