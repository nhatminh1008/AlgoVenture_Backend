package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.*;
import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GameplayPrefixTraceTest {
  private static GameplayActionRequest a(String kind, int index) { return new GameplayActionRequest(kind, index); }
  private static GameplayActionRequest a(String kind, int index, int target) { return new GameplayActionRequest(kind, index, target); }

  @Test void matrixGraphRequiresRealBacktracksAndFinishesAtTheGoal() {
    var input = new ObjectMapper().valueToTree(Map.of("rows", 3, "columns", 3, "phase", "traverse",
        "walls", java.util.Collections.nCopies(9, false),
        "graph", Map.of("slots", List.of(0, 1, 4, 5, 7, 3, 8, 2, 6),
            "links", List.of(List.of(0, 1), List.of(0, 5), List.of(1, 2), List.of(1, 7),
                List.of(2, 3), List.of(2, 4), List.of(4, 6), List.of(4, 8), List.of(5, 8)))));
    var dfs = List.of(a("select", 0), a("select", 1), a("select", 2), a("select", 3),
        a("backtrack", 3), a("select", 4), a("select", 8));
    assertTrue(MatrixTrace.verifies("matrix-dfs", input, dfs));
    var atDeadEnd = dfs.subList(0, 4);
    var jump = new ArrayList<>(atDeadEnd); jump.add(a("select", 4));
    assertFalse(MatrixTrace.validatePrefix("matrix-dfs", input, jump));
    assertFalse(MatrixTrace.validatePrefix("matrix-dfs", input, List.of(a("select", 0), a("select", 1), a("backtrack", 1))));
    var wrongPop = new ArrayList<>(atDeadEnd); wrongPop.add(a("backtrack", 2));
    assertFalse(MatrixTrace.validatePrefix("matrix-dfs", input, wrongPop));
    var bfs = List.of(a("select", 0), a("select", 1), a("select", 5), a("select", 7), a("select", 2), a("select", 8));
    assertTrue(MatrixTrace.verifies("matrix-bfs", input, bfs));
    assertFalse(MatrixTrace.validatePrefix("matrix-bfs", input, List.of(a("select", 0), a("select", 5))));
    assertFalse(MatrixTrace.validatePrefix("matrix-bfs", input, List.of(a("select", 0), a("backtrack", 0))));
    ((com.fasterxml.jackson.databind.node.ArrayNode) input.path("graph").path("links"))
        .add(new ObjectMapper().createArrayNode().add(0).add(2));
    assertFalse(MatrixTrace.validatePrefix("matrix-bfs", input, List.of()), "A diagonal link is not valid.");
  }

  @Test void sortPrefixesGradeWrongChoicesBeforeCompletion() {
    var deck = List.of(3, 1, 2);
    var traces = Map.of(
        "selection", List.of(a("select", 1), a("select", 2)),
        "insertion", List.of(a("lift", 1), a("shift", 0), a("insert", 1), a("lift", 2), a("shift", 0), a("insert", 2)),
        "quick", List.of(a("pivot", 2), a("small", 1), a("large", 0)),
        "merge", List.of(a("split", 0, 1), a("split", 1, 2), a("split", 2, 2), a("split", 1, 3), a("split", 2, 4),
            a("merge", 1, 2), a("merge", 2, 2), a("merge", 1, 0), a("merge", 2, 0), a("merge", 0, 0)));
    traces.forEach((lesson, steps) -> {
      for (int length = 0; length <= steps.size(); length++)
        assertTrue(SortTrace.validatePrefix(lesson, deck, steps.subList(0, length)), lesson + ":" + length);
      assertTrue(SortTrace.verifies(lesson, deck, steps));
      var afterEnd = new ArrayList<>(steps); afterEnd.add(a("select", 0));
      assertFalse(SortTrace.validatePrefix(lesson, deck, afterEnd));
    });
    assertFalse(SortTrace.validatePrefix("selection", deck, List.of(a("select", 2))));
    assertFalse(SortTrace.validatePrefix("insertion", deck, List.of(a("lift", 1), a("insert", 1))));
    assertFalse(SortTrace.validatePrefix("quick", deck, List.of(a("pivot", 2), a("large", 1))));
    assertFalse(SortTrace.validatePrefix("merge", deck, List.of(a("split", 0, 2))));
  }

  @Test void searchPrefixesKeepValidUnfinishedRangeChoices() {
    var deck = List.of(1, 3, 5, 7, 9);
    assertTrue(SearchTrace.validateLinearPrefix(deck, 3, List.of(a("scan", 0))));
    assertFalse(SearchTrace.validateLinearPrefix(deck, 3, List.of(a("scan", 1))));
    assertTrue(SearchTrace.validateLinearPrefix(deck, 3, List.of(a("scan", 0), a("scan", 1), a("claim", 1))));
    assertTrue(SearchTrace.validateBinaryPrefix(deck, 9, List.of(a("choose-middle", 2))));
    assertFalse(SearchTrace.validateBinaryPrefix(deck, 9, List.of(a("choose-middle", 2), a("move-right", 1))));
    assertTrue(SearchTrace.validateBinaryPrefix(deck, 9, List.of(a("choose-middle", 2), a("move-left", 3), a("choose-middle", 4))));
    assertFalse(SearchTrace.validateBinaryPrefix(deck, 9, List.of(a("choose-middle", 0))));
  }

  @Test void allSixCollectionOperationsRejectWrongEndAndDuplicateSteps() {
    for (String lesson : List.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek")) {
      String operation = lesson.substring(lesson.indexOf('-') + 1);
      boolean stack = lesson.startsWith("stack-"), peek = operation.equals("peek");
      var steps = new ArrayList<GameplayActionRequest>();
      for (int n = 0; n < (peek ? 5 : 3); n++) {
        int card = peek ? n / 2 : n;
        steps.add(a(peek && n % 2 == 1 ? stack ? "pop" : "dequeue" : operation,
            stack && !operation.equals("push") ? 2 - card : card));
        assertTrue(CollectionTrace.validatePrefix(lesson, 3, steps), lesson);
      }
      assertTrue(CollectionTrace.verifies(lesson, 3, steps));
      assertFalse(CollectionTrace.validatePrefix(lesson, 3, List.of(a(operation, 1))));
      steps.add(steps.getLast());
      assertFalse(CollectionTrace.validatePrefix(lesson, 3, steps));
    }
  }

  @Test void graphPrefixesGradeQueueStackShortestDistanceAndBudget() {
    var traces = Map.of("graph-basics", List.of(a("build", 0), a("build", 2), a("build", 5), a("build", 9)),
        "bfs", List.of(a("visit", 0), a("visit", 1), a("visit", 2), a("visit", 3)),
        "dfs", List.of(a("visit", 0), a("visit", 1), a("visit", 3), a("visit", 4)),
        "dijkstra", List.of(a("settle", 0), a("settle", 2), a("settle", 1), a("settle", 4), a("settle", 6)));
    traces.forEach((lesson, steps) -> {
      var board = GraphTrace.board(lesson, 0);
      for (int n = 0; n <= steps.size(); n++) assertTrue(GraphTrace.validatePrefix(lesson, board, steps.subList(0, n)), lesson + ":" + n);
      assertTrue(GraphTrace.verifies(lesson, board, steps), lesson);
      assertFalse(GraphTrace.validatePrefix(lesson, board, List.of(a("wrong", 0))));
    });
    assertFalse(GraphTrace.validatePrefix("dijkstra", GraphTrace.board("dijkstra", 0), List.of(a("settle", 0), a("settle", 1))));
    assertFalse(GraphTrace.validatePrefix("bfs", GraphTrace.board("bfs", 0), List.of(a("visit", 0), a("visit", 2))));
  }

  @Test void linkedPrefixesRetainOrderingAndReachabilityRules() {
    assertTrue(LinkedStructureTrace.validatePrefix("linked-list", 1, List.of(a("discover", 3))));
    assertFalse(LinkedStructureTrace.validatePrefix("linked-list", 1, List.of(a("discover", 3), a("discover", 3))));
    assertTrue(LinkedStructureTrace.validatePrefix("linked-insertion", 1, List.of(a("place", 2, 0), a("connect", 2, 8))));
    assertFalse(LinkedStructureTrace.validatePrefix("linked-insertion", 1, List.of(a("place", 2, 0), a("connect", 0, 2))));
    assertTrue(LinkedStructureTrace.validatePrefix("linked-deletion", 1, List.of(a("connect", 0, 1))));
    assertFalse(LinkedStructureTrace.validatePrefix("linked-deletion", 1, List.of(a("discard", 8))));
    assertTrue(LinkedStructureTrace.validatePrefix("linked-reversal", 1, List.of(a("link", 8, 0))));
    assertFalse(LinkedStructureTrace.validatePrefix("linked-reversal", 1, List.of(a("head", 8))));
  }

  @Test void treeWorkGradesActualPartialRoundInsteadOfWaitingForFinalWin() {
    var tree = new TreeWorkTrace.Round(Map.of(0, 50, 1, 25, 2, 75), List.of(25), List.of(0, 1, 2));
    assertTrue(TreeWorkTrace.validateRoundPrefix("bst-search", 0, tree, List.of(a("visit", 0))));
    assertFalse(TreeWorkTrace.validateRoundPrefix("bst-search", 0, tree, List.of(a("visit", 0), a("visit", 2))));
    assertTrue(TreeWorkTrace.verifiesRound("bst-search", 0, tree, List.of(a("visit", 0), a("visit", 1))));
    var insertion = new TreeWorkTrace.Round(Map.of(0, 50), List.of(25), List.of(0, 1, 2));
    assertTrue(TreeWorkTrace.validateRoundPrefix("bst-insert", 0, insertion, List.of(a("visit", 0))));
    assertTrue(TreeWorkTrace.verifiesRound("bst-insert", 0, insertion, List.of(a("visit", 0), a("insert", 1, 25))));
    assertFalse(TreeWorkTrace.validateRoundPrefix("bst-insert", 0, insertion, List.of(a("visit", 0), a("insert", 2, 25))));
    assertTrue(TreeWorkTrace.verifiesRound("bst-delete", 0, tree, List.of(a("visit", 0), a("visit", 1), a("remove", 1))));
    var basics = new TreeWorkTrace.Round(Map.of(0, 50, 1, 25, 2, 75), List.of(), List.of(0, 1, 2));
    assertTrue(TreeWorkTrace.validateRoundPrefix("tree-basics", 0, basics, List.of(a("node", 0, 50))));
    assertFalse(TreeWorkTrace.validateRoundPrefix("tree-basics", 0, basics, List.of(a("node", 0, 50), a("node", 1, 75))));
    assertTrue(TreeWorkTrace.verifiesRound("tree-basics", 0, basics,
        List.of(a("node", 0, 50), a("node", 1, 25), a("remove", 0),
            a("node", 0, 25), a("node", 2, 50), a("node", 6, 75))));
    assertFalse(TreeWorkTrace.validateRoundPrefix("tree-basics", 0, basics, List.of(a("node", 1, 25))));
  }

  @Test void reversalTelemetryReplaysPointersAndRejectsUnsafeIntermediateLinks() {
    var steps = List.of(a("link", 8, 0), a("pointer", 1, 3), a("link", 3, 8), a("pointer", 1, 6), a("link", 6, 3));
    for (int n = 0; n <= steps.size(); n++)
      assertTrue(LinkedStructureTrace.validateReversalTelemetryPrefix(1, steps.subList(0, n)), "prefix " + n);
    assertTrue(LinkedStructureTrace.verifiesReversalTelemetry(1, steps));
    assertFalse(LinkedStructureTrace.validateReversalTelemetryPrefix(1, List.of(a("link", 3, 8))));
    assertFalse(LinkedStructureTrace.validateReversalTelemetryPrefix(1, List.of(a("pointer", 1, 99))));
    assertFalse(LinkedStructureTrace.verifiesReversalTelemetry(1, List.of(a("link", 8, 0))));
  }

  @Test void allMatrixAlgorithmsGradeWrongGesturesAndCompleteCorrectSequences() throws Exception {
    var json = new ObjectMapper();
    var row = json.readTree("{\"rows\":2,\"columns\":3,\"phase\":\"locate\",\"targets\":[2,4,0]}");
    assertTrue(MatrixTrace.validatePrefix("matrix", row, List.of(a("select", 2))));
    assertFalse(MatrixTrace.validatePrefix("matrix", row, List.of(a("select", 1))));
    assertTrue(MatrixTrace.verifies("matrix", row, List.of(a("select", 2), a("select", 4), a("select", 0))));
    var transpose = json.readTree("{\"rows\":3,\"columns\":2,\"phase\":\"place\"}");
    var placed = new ArrayList<GameplayActionRequest>();
    for (int card = 0; card < 6; card++) placed.add(a("place", card, card % 3 * 2 + card / 3));
    assertTrue(MatrixTrace.verifies("matrix-transpose", transpose, placed));
    assertFalse(MatrixTrace.validatePrefix("matrix-transpose", transpose, List.of(a("place", 1, 1))));
    var spiral = json.readTree("{\"rows\":2,\"columns\":3,\"phase\":\"traverse\"}");
    assertTrue(MatrixTrace.verifies("matrix-spiral", spiral, List.of(0,1,2,5,4,3).stream().map(i -> a("select", i)).toList()));
    assertFalse(MatrixTrace.validatePrefix("matrix-spiral", spiral, List.of(a("select", 0), a("select", 3))));
    var walk = json.readTree("{\"rows\":2,\"columns\":2,\"phase\":\"traverse\",\"walls\":[false,false,false,false]}");
    assertTrue(MatrixTrace.verifies("matrix-bfs", walk, List.of(0,1,2,3).stream().map(i -> a("select", i)).toList()));
    assertFalse(MatrixTrace.validatePrefix("matrix-bfs", walk, List.of(a("select", 0), a("select", 2))));
    assertTrue(MatrixTrace.verifies("matrix-dfs", walk, List.of(a("select", 0), a("select", 2), a("select", 3))));
    assertTrue(MatrixTrace.verifies("matrix-dfs", walk, List.of(a("select", 0), a("select", 1), a("select", 3))));
    assertFalse(MatrixTrace.validatePrefix("matrix-dfs", walk, List.of(a("select", 0), a("select", 3))));
    assertFalse(MatrixTrace.validatePrefix("matrix-bfs", json.readTree("{\"rows\":99,\"columns\":2}"), List.of()));
  }
}
