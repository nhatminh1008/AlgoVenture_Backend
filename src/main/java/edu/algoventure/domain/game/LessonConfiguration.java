package edu.algoventure.domain.game;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public record LessonConfiguration(int timeLimit, List<Integer> starThresholds, boolean hintsAllowed,
                                  List<String> prerequisites, String sortOrder) {
    public LessonConfiguration(int timeLimit, List<Integer> starThresholds, boolean hintsAllowed, List<String> prerequisites) {
        this(timeLimit, starThresholds, hintsAllowed, prerequisites, "random");
    }
    public static final int MIN_TIME_SECONDS = 10;
    public static final int MAX_TIME_SECONDS = 86400;
    public static final int DEFAULT_TIME_SECONDS = 300;
    private static final List<Integer> DEFAULT_STARS = List.of(100, 200, 300);
    private static final Set<String> DIFFICULTY_PRESETS = Set.of(
            "bubble", "selection", "insertion", "merge", "quick", "linear", "binary",
            "stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek",
            "graph-basics", "bfs", "dfs", "dijkstra");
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
        return new LessonConfiguration(limit, validStars ? List.copyOf(stars) : DEFAULT_STARS,
                json.path("hintsAllowed").asBoolean(true), List.copyOf(prerequisites), json.path("sortOrder").asText("random"));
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
