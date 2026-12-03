package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.service.GameFeatures;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CollectionPracticeService {
    private static final String QUEUE = "queue-dequeue";
    private static final String LEGACY_EXERCISE = "queue-dequeue-four-v1";
    private static final double TARGET_CORRECTNESS = 0.70;

    private final TopicEntryService map;
    private final GameFeatures features;
    private final ObjectMapper json;
    private final GameplayObservationEvaluator evaluator;
    private final AdaptiveGateway ai;
    private List<Exercise> dequeueExercises;
    private List<Exercise> otherExercises;

    private record Exercise(String id, String lessonId, List<Integer> input) {}

    public record Score(String exerciseId, double predictedCorrectness) {}
    public record Selection(String exerciseId, String modelVersion, double predictedCorrectness, List<Score> candidateScores) {}

    @Value("classpath:queue-dequeue-practice.json")
    void loadDequeueExercises(Resource catalog) throws IOException {
        dequeueExercises = readExercises(catalog, QUEUE);
    }

    @Value("classpath:collection-next-play.json")
    void loadOtherExercises(Resource catalog) throws IOException {
        otherExercises = readExercises(catalog, null);
    }

    private List<Exercise> readExercises(Resource catalog, String defaultLesson) throws IOException {
        try (var stream = catalog.getInputStream()) {
            return List.of(json.readValue(stream, Exercise[].class)).stream()
                    .map(row -> new Exercise(row.id(), row.lessonId() == null ? defaultLesson : row.lessonId(), row.input()))
                    .toList();
        }
    }

    private List<Exercise> exercises(String lesson) {
        return QUEUE.equals(lesson) ? dequeueExercises
                : otherExercises.stream().filter(row -> lesson.equals(row.lessonId())).toList();
    }

    boolean supports(String lesson) {
        return !exercises(lesson).isEmpty();
    }

    Selection rank(String lesson, List<AdaptiveGateway.Observation> history) {
        if (history.isEmpty() || !features.enabled("practice") || !features.enabled("adaptive")) return null;
        String kc = GameplayObservationEvaluator.kcId(lesson);
        var candidates = exercises(lesson).stream().map(exercise -> {
            JsonNode snapshot = json.valueToTree(Map.of("input", exercise.input(),
                    "collectionRulesVersion", CollectionTrace.SINGLE_PEEK_VERSION));
            return new AdaptiveGateway.Candidate(exercise.id(), evaluator.questionId(lesson, 1, snapshot, List.of()), kc);
        }).toList();
        if (candidates.isEmpty()) return null;
        var request = new AdaptiveGateway.Request(1, GameplayObservationEvaluator.TARGET,
                GameplayObservationEvaluator.ENCODING, history, candidates, lesson);
        var result = ai.recommend(request);
        if (QUEUE.equals(lesson) && "unmapped_game_items".equals(result.getReasonCode())) {
            request.setCandidates(candidates.stream().filter(candidate -> LEGACY_EXERCISE.equals(candidate.getId())).toList());
            result = ai.recommend(request);
        }
        return select(result);
    }

    static Selection select(AdaptiveGateway.Result result) {
        if (!"ready".equals(result.getStatus()) || !"simplekt".equals(result.getModelArchitecture())
                || Boolean.TRUE.equals(result.getTestOnly()) || result.getCandidatePredictions() == null || result.getCandidatePredictions().isEmpty()) {
            return null;
        }
        var scores = result.getCandidatePredictions().stream()
                .map(value -> new Score(value.exerciseId(), value.predictedCorrectness())).toList();
        var nearest = scores.stream().min(Comparator
                .comparingDouble((Score score) -> Math.rint(Math.abs(score.predictedCorrectness() - TARGET_CORRECTNESS) * 1e12))
                .thenComparing(Score::exerciseId)).orElseThrow();
        if (!nearest.exerciseId().equals(result.getExerciseId())) return null;
        return new Selection(nearest.exerciseId(), result.getModelVersion(), nearest.predictedCorrectness(), scores);
    }

    public List<Integer> reviewInput(String user, String lesson, String assignment, String exercise) {
        if (assignment != null || !supports(lesson) || !map.canAccess(user, lesson)) {
            throw new ResourceNotFoundException();
        }
        features.requireEnabled("practice");
        features.requireEnabled("adaptive");
        return exercises(lesson).stream().filter(row -> row.id().equals(exercise)).map(Exercise::input).findFirst()
                .orElseThrow(ResourceNotFoundException::new);
    }
}
