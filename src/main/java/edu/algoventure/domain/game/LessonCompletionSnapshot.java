package edu.algoventure.domain.game;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Predicate;

public final class LessonCompletionSnapshot {
    private static final List<Integer> REQUIRED_LINKED_STAGES = List.of(1, 2, 3);

    private final Predicate<String> currentLesson;
    private final Map<String, Boolean> completed = new LinkedHashMap<>();
    private final Map<String, NavigableMap<Integer, Instant>> linkedStages = new LinkedHashMap<>();

    public LessonCompletionSnapshot(Predicate<String> currentLesson) {
        this.currentLesson = currentLesson;
    }

    public void add(String lessonId, int stage, Instant completedAt) {
        if ("tree-traversal".equals(lessonId)) {
            completed.put("tree-dfs", true);
            completed.put("tree-bfs", true);
            return;
        }
        if (!currentLesson.test(lessonId)) return;
        if (!lessonId.startsWith("linked-")) {
            completed.put(lessonId, true);
            return;
        }
        if (REQUIRED_LINKED_STAGES.contains(stage)) {
            linkedStages.computeIfAbsent(lessonId, key -> new TreeMap<>()).putIfAbsent(stage, completedAt);
        }
    }

    public boolean hasLinkedStage(String lessonId, int stage) {
        var stages = linkedStages.get(lessonId);
        return stages != null && stages.containsKey(stage);
    }

    public boolean hasPreviousLinkedStages(String lessonId, int stage) {
        return REQUIRED_LINKED_STAGES.stream().filter(previous -> previous < stage)
                .allMatch(previous -> hasLinkedStage(lessonId, previous));
    }

    public boolean isComplete(String lessonId) {
        var stages = linkedStages.get(lessonId);
        return completed.containsKey(lessonId) || stages != null && stages.size() == REQUIRED_LINKED_STAGES.size();
    }

    public Map<String, Boolean> completed() {
        var result = new LinkedHashMap<>(completed);
        linkedStages.keySet().stream().filter(this::isComplete).forEach(lessonId -> result.put(lessonId, true));
        return result;
    }

    public Map<String, List<Integer>> linkedLevels() {
        var levels = new LinkedHashMap<String, List<Integer>>();
        linkedStages.forEach((lessonId, stages) -> levels.put(lessonId, List.copyOf(stages.keySet())));
        return levels;
    }

    public LinkedProgress linkedProgress(String lessonId) {
        var stages = linkedStages.get(lessonId);
        if (stages == null) return new LinkedProgress(0, null);
        Instant completedAt = isComplete(lessonId) ? stages.values().stream().max(Instant::compareTo).orElseThrow() : null;
        return new LinkedProgress(stages.lastKey(), completedAt);
    }

    public record LinkedProgress(int highestStage, Instant completedAt) {
        public String status() {
            return completedAt == null ? "in_progress" : "completed";
        }
    }
}
