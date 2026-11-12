package edu.algoventure.domain.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

public final class LessonCompletionSnapshot {
  private static final List<Integer> REQUIRED_LINKED_STAGES = List.of(1, 2, 3);

  private final Predicate<String> currentLesson;
  private final Map<String, Boolean> completed = new LinkedHashMap<>();
  private final Map<String, List<Integer>> linkedLevels = new LinkedHashMap<>();

  public LessonCompletionSnapshot(Predicate<String> currentLesson) {
    this.currentLesson = currentLesson;
  }

  public void add(String lessonId, int stage) {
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
    linkedLevels.computeIfAbsent(lessonId, key -> new ArrayList<>()).add(stage);
  }

  public boolean hasLinkedStage(String lessonId, int stage) {
    return linkedLevels.getOrDefault(lessonId, List.of()).contains(stage);
  }

  public boolean isComplete(String lessonId) {
    return completed.containsKey(lessonId)
        || linkedLevels.getOrDefault(lessonId, List.of()).containsAll(REQUIRED_LINKED_STAGES);
  }

  public Map<String, Boolean> completed() {
    var result = new LinkedHashMap<>(completed);
    linkedLevels.keySet().stream().filter(this::isComplete).forEach(lessonId -> result.put(lessonId, true));
    return result;
  }

  public Map<String, List<Integer>> linkedLevels() {
    return linkedLevels;
  }
}
