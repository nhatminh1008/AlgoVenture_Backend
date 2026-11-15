package edu.algoventure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.GraphTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Fixed small boards with one independently known legal first gesture for every non-Bubble lesson. */
final class GameplayObservationCases {
  record Case(String lesson, JsonNode input, String action, int index, Integer target) {
    @Override public String toString() { return lesson; }
  }
  static Stream<Case> all() {
    var json = new ObjectMapper();
    var cases = new ArrayList<Case>();
    var sort = Map.of("input", List.of(3, 1, 2));
    cases.add(c(json, "selection", sort, "select", 1, null));
    cases.add(c(json, "insertion", sort, "lift", 1, null));
    cases.add(c(json, "merge", sort, "split", 0, 1));
    cases.add(c(json, "quick", sort, "pivot", 2, null));
    cases.add(c(json, "linear", Map.of("values", List.of(1, 3, 5), "target", 5), "scan", 0, null));
    cases.add(c(json, "binary", Map.of("values", List.of(1, 3, 5), "target", 5), "choose-middle", 1, null));
    for (String lesson : List.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek"))
      cases.add(c(json, lesson, sort, lesson.substring(lesson.indexOf('-') + 1),
          lesson.startsWith("stack-") && !lesson.endsWith("push") ? 2 : 0, null));
    cases.add(c(json, "linked-list", Map.of("stage", 1), "discover", 0, null));
    cases.add(c(json, "linked-insertion", Map.of("stage", 1), "place", 2, 0));
    cases.add(c(json, "linked-deletion", Map.of("stage", 1), "connect", 0, 1));
    cases.add(c(json, "linked-reversal", Map.of("stage", 1), "link", 8, 0));
    cases.add(c(json, "linked-traversal", Map.of("stage", 1, "values", List.of(8, 3, 6, 1, 2)), "visit", 0, null));
    cases.add(c(json, "linked-search", Map.of("stage", 1, "values", List.of(8, 3, 6, 1, 2), "target", 6), "visit", 0, null));
    var nodes = Map.of("0", 50, "1", 25, "2", 75);
    for (String lesson : List.of("tree-basics", "bst-search", "bst-insert", "bst-delete")) {
      var round = Map.of("nodes", nodes, "tasks", lesson.equals("tree-basics") ? List.of() : List.of(lesson.equals("bst-insert") ? 10 : 25),
          "layoutSlots", List.of(0, 1, 2, 3, 4));
      cases.add(c(json, lesson, Map.of("rounds", List.of(round), "roundIndex", 0),
          lesson.equals("tree-basics") ? "node" : "visit", 0, lesson.equals("tree-basics") ? 50 : null));
    }
    cases.add(c(json, "tree-dfs", Map.of("breadthFirst", false, "flexibleWithinLevel", false, "sizes", List.of(7, 7, 7)), "visit", 0, 0));
    cases.add(c(json, "tree-bfs", Map.of("breadthFirst", true, "flexibleWithinLevel", true, "sizes", List.of(3, 5, 7)), "visit", 0, 0));
    cases.add(c(json, "matrix", Map.of("rows", 2, "columns", 3, "phase", "locate", "targets", List.of(2, 4, 0)), "select", 2, null));
    cases.add(c(json, "matrix-transpose", Map.of("rows", 3, "columns", 2, "phase", "place"), "place", 0, 0));
    cases.add(c(json, "matrix-spiral", Map.of("rows", 2, "columns", 3, "phase", "traverse"), "select", 0, null));
    for (String lesson : List.of("matrix-bfs", "matrix-dfs"))
      cases.add(c(json, lesson, Map.of("rows", 2, "columns", 2, "phase", "traverse", "walls", List.of(false, false, false, false)), "select", 0, null));
    for (String lesson : List.of("graph-basics", "bfs", "dfs", "dijkstra"))
      cases.add(c(json, lesson, GraphTrace.board(lesson, 0), lesson.equals("graph-basics") ? "build" : lesson.equals("dijkstra") ? "settle" : "visit", 0, null));
    if (cases.size() != 33) throw new IllegalStateException("Expected 33 non-Bubble lessons");
    return cases.stream();
  }
  private static Case c(ObjectMapper json, String lesson, Object input, String action, int index, Integer target) {
    return new Case(lesson, json.valueToTree(input), action, index, target);
  }
}
