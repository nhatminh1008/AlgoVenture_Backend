package edu.algoventure.domain.game;

import java.util.List;

public final class LessonPrerequisites {
    private static final List<List<String>> ROUTES = List.of(
            List.of("bubble", "selection", "insertion", "merge", "quick"),
            List.of("linear", "binary"),
            List.of("matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs"),
            List.of("linked-list", "linked-traversal", "linked-search", "linked-insertion", "linked-deletion", "linked-reversal"),
            List.of("tree-basics", "tree-dfs", "tree-bfs", "bst-search", "bst-insert", "bst-delete"),
            List.of("graph-basics", "bfs", "dfs", "dijkstra"));

    private LessonPrerequisites() {
    }

    public static List<String> requiredBefore(String lessonId) {
        if ("stack-mixed".equals(lessonId)) return List.of("stack-push", "stack-pop", "stack-peek");
        if ("queue-mixed".equals(lessonId)) return List.of("queue-enqueue", "queue-dequeue", "queue-peek");
        for (var route : ROUTES) {
            int index = route.indexOf(lessonId);
            if (index >= 0) return route.subList(0, index);
        }
        return List.of();
    }
}
