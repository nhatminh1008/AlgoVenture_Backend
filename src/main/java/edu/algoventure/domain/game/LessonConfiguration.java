package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.enums.GameDifficulty;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

public record LessonConfiguration(int timeLimit, List<Integer> starThresholds, boolean hintsAllowed,
                                  List<String> prerequisites, String sortOrder, Map<String, Integer> timeLimitsByDifficulty) {
    public static final int MIN_TIME_SECONDS = 10;
    public static final int MAX_TIME_SECONDS = 86400;
    public static final int DEFAULT_TIME_SECONDS = 300;
    private static final List<Integer> DEFAULT_STARS = List.of(100, 200, 300);
    public static final Set<String> DIFFICULTY_PRESETS = Set.of(
            "bubble", "selection", "insertion", "merge", "quick", "linear", "binary",
            "stack-mixed", "queue-mixed",
            "graph-basics", "bfs", "dfs", "dijkstra");
    private static final Set<String> STAGED_DIFFICULTIES = Set.of(
            "linked-list", "linked-insertion", "linked-deletion", "linked-reversal", "linked-traversal", "linked-search");
    private static final Set<String> POINTS = Set.of(
            "selection", "insertion", "merge", "quick", "linear", "binary",
            "tree-basics", "tree-dfs", "tree-bfs", "bst-search", "bst-insert", "bst-delete");

    public static LessonConfiguration from(JsonNode json) {
        int limit = json.path("timeLimit").asInt(DEFAULT_TIME_SECONDS);
        if (limit < MIN_TIME_SECONDS || limit > MAX_TIME_SECONDS) limit = DEFAULT_TIME_SECONDS;
        var stars = new ArrayList<Integer>();
        json.path("starThresholds").forEach(item -> stars.add(item.asInt(0)));
        var prerequisites = new ArrayList<String>();
        json.path("prerequisites").forEach(item -> {
            if (item.isTextual()) prerequisites.add(item.textValue());
        });
        boolean validStars = stars.size() == 3 && stars.get(0) > 0
                && stars.get(0) < stars.get(1) && stars.get(1) < stars.get(2);
        var difficultyLimits = new HashMap<String, Integer>();
        for (var difficulty : GameDifficulty.values()) {
            int seconds = json.path("timeLimitsByDifficulty").path(difficulty.value()).asInt();
            if (seconds >= MIN_TIME_SECONDS && seconds <= MAX_TIME_SECONDS)
                difficultyLimits.put(difficulty.value(), seconds);
        }
        return new LessonConfiguration(limit, validStars ? List.copyOf(stars) : DEFAULT_STARS,
                json.path("hintsAllowed").asBoolean(true), List.copyOf(prerequisites), json.path("sortOrder").asText("random"), Map.copyOf(difficultyLimits));
    }

    public static OptionalInt assignmentTimeLimit(Map<?, ?> config) {
        return config != null && config.get("timeLimitSeconds") instanceof Number seconds
                ? OptionalInt.of(seconds.intValue()) : OptionalInt.empty();
    }

    public static boolean isSearchOrGraph(String lessonId) {
        return "linear".equals(lessonId) || "binary".equals(lessonId) || GraphTrace.supports(lessonId);
    }

    // Class assignments must not inherit a particular player's map progression.
    // Graph Basics retains the easy introductory board shared by Unity and the web.
    public static GameDifficulty assignedSearchOrGraphDifficulty(String lessonId, Map<?, ?> config) {
        if (config != null && config.get("difficulty") instanceof String value)
            return GameDifficulty.fromValue(value);
        return "graph-basics".equals(lessonId) ? GameDifficulty.EASY : GameDifficulty.HARD;
    }

    public int timeLimitFor(String difficulty) {
        return timeLimitsByDifficulty.getOrDefault(difficulty, timeLimit);
    }

    public List<Integer> mapStageTimeLimits(boolean stageTimers, String assignmentId) {
        if (!stageTimers || assignmentId != null || timeLimitsByDifficulty.isEmpty()) return null;
        return List.of(timeLimitFor("easy"), timeLimitFor("medium"), timeLimitFor("hard"));
    }

    public static boolean hasCourseStageTimeLimits(String id) {
        return TreeTraversalTrace.supports(id) || TreeWorkTrace.supports(id) || MatrixTrace.supports(id);
    }

    public static boolean hasDifficultyTimeLimits(String id) {
        return DIFFICULTY_PRESETS.contains(id) || STAGED_DIFFICULTIES.contains(id) || hasCourseStageTimeLimits(id);
    }

    public static boolean hasDifficultyPresets(String id) {
        return DIFFICULTY_PRESETS.contains(id);
    }

    public static boolean hasScoreThresholds(String id) {
        return POINTS.contains(id);
    }

    public static boolean hasHints(String id) {
        return "insertion".equals(id);
    }
}
