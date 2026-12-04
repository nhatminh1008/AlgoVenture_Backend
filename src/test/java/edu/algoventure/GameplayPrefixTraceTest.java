package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.*;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GameplayPrefixTraceTest {
  private static GameplayActionRequest a(String kind, int index) { return new GameplayActionRequest(kind, index); }
  private static GameplayActionRequest a(String kind, int index, int target) { return new GameplayActionRequest(kind, index, target); }

  @Test void everyAvailablePositioningGoalCanBeReachedAndChecked() {
    for (boolean queue : new boolean[] {false, true}) {
      String add = queue ? "enqueue" : "push";
      String remove = queue ? "dequeue" : "pop";
      for (var difficulty : List.of(GameDifficulty.EASY, GameDifficulty.MEDIUM)) {
        int size = CollectionMixedTrace.inputSize(difficulty);
        int initial = size - 1;
        var outsidePositions = new ArrayList<Integer>();
        for (int card = 0; card < size; card++) {
          for (int position = 0; position < size; position++) {
            var goal = new CollectionMixedTrace.Goal(card, position);
            if (!CollectionMixedTrace.validGoal(queue, difficulty, goal)) continue;
            if (card == initial) outsidePositions.add(position);
            var state = new CollectionMixedTrace.Placement(queue, difficulty, goal);
            assertFalse(state.apply(a("check", card)));
            assertFalse(state.apply(a(add, 0)));
            for (int i = 0; i < initial; i++)
              assertTrue(state.apply(a(remove, queue ? i : initial - 1 - i)));
            assertFalse(state.apply(a(remove, 0)));
            int count = card == initial ? size : initial;
            var order = new ArrayList<Integer>();
            for (int i = 0; i < count; i++) if (i != card) order.add(i);
            order.add(queue ? position : count - 1 - position, card);
            for (int id : order) assertTrue(state.apply(a(add, id)));
            assertTrue(state.apply(a("check", card)));
            assertTrue(state.finished());
            assertFalse(state.apply(a("peek", card)));
          }
        }
        assertEquals(difficulty == GameDifficulty.EASY ? List.of(0, size - 1)
            : java.util.stream.IntStream.range(0, size).boxed().toList(), outsidePositions);
      }
    }
  }

  @Test void orderingRoundsFinishAutomaticallyOnlyWhenTheFullDeckIsSorted() {
    for (boolean queue : new boolean[] {false, true}) {
      String add = queue ? "enqueue" : "push", remove = queue ? "dequeue" : "pop";
      for (String order : List.of("ascending", "descending")) {
        boolean increasing = queue != "descending".equals(order);
        for (var values : List.of(List.of(12, 1, 17, 10), List.of(8, 4, 13, 6, 2, 15), List.of(12, 1, 17, 10, 9, 7, 5, 14))) {
          var state = new CollectionMixedTrace.Placement(queue, values, order);
          int size = values.size();
          int end = queue ? 0 : size - 1;
          assertFalse(state.apply(a("check", end)));
          assertFalse(state.apply(a(add, end)));
          assertFalse(state.apply(a(remove, queue ? 1 : 0)));
          for (int i = 0; i < size; i++) assertTrue(state.apply(a(remove, queue ? i : size - 1 - i)));
          var sorted = java.util.stream.IntStream.range(0, size).boxed()
              .sorted(java.util.Comparator.comparingInt(id -> increasing ? values.get(id) : -values.get(id))).toList();
          for (int id : sorted) {
            assertFalse(state.finished());
            assertTrue(state.apply(a(add, id)));
          }
          assertEquals(sorted, state.cards());
          assertTrue(state.finished());
          assertFalse(state.apply(a("peek", sorted.get(end))));
        }
      }
    }
  }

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

  @Test void manualBfsAcceptsEitherNeighborOrderAndEnforcesDiscoveryAndFifo() {
    var preset = GraphTrace.board("bfs", 0);
    var board = new GraphTrace.Board(preset.edges(), 0, true);
    var leftFirst = List.of(a("visit", 0), a("enqueue", 1), a("enqueue", 2), a("visit", 1),
        a("enqueue", 3), a("visit", 2), a("visit", 3));
    var rightFirst = List.of(a("visit", 0), a("enqueue", 2), a("enqueue", 1), a("visit", 2),
        a("visit", 1), a("enqueue", 3), a("visit", 3));
    for (var moves : List.of(leftFirst, rightFirst)) {
      assertTrue(GraphTrace.verifies("bfs", board, moves));
      for (int step = 0; step < moves.size(); step++)
        assertTrue(GraphTrace.validatePrefix("bfs", board, moves.subList(0, step)));
    }
    assertFalse(GraphTrace.validatePrefix("bfs", board, List.of(a("enqueue", 1))));
    assertFalse(GraphTrace.validatePrefix("bfs", board, List.of(a("visit", 0), a("enqueue", 3))));
    assertFalse(GraphTrace.validatePrefix("bfs", board, List.of(a("visit", 0), a("enqueue", 1), a("enqueue", 1))));
    assertFalse(GraphTrace.validatePrefix("bfs", board, List.of(a("visit", 0), a("enqueue", 1), a("visit", 1))));
    assertFalse(GraphTrace.validatePrefix("bfs", board,
        List.of(a("visit", 0), a("enqueue", 1), a("enqueue", 2), a("visit", 2))));
    assertFalse(GraphTrace.verifies("bfs", board, leftFirst.subList(0, leftFirst.size() - 1)));
    assertFalse(GraphTrace.verifies("bfs", preset, leftFirst));
  }

  @Test void manualDfsAcceptsEitherBranchAndVerifiesEveryBacktrack() {
    var preset = GraphTrace.board("bfs", 0);
    var board = new GraphTrace.Board(preset.edges(), 0, true);
    var leftFirst = List.of(a("visit", 0), a("visit", 1), a("visit", 3),
        a("backtrack", 3), a("backtrack", 1), a("visit", 2));
    var rightFirst = List.of(a("visit", 0), a("visit", 2), a("backtrack", 2), a("visit", 1), a("visit", 3));
    for (var moves : List.of(leftFirst, rightFirst)) {
      assertTrue(GraphTrace.verifies("dfs", board, moves));
      for (int step = 0; step < moves.size(); step++)
        assertTrue(GraphTrace.validatePrefix("dfs", board, moves.subList(0, step)));
    }
    assertFalse(GraphTrace.validatePrefix("dfs", board, List.of(a("visit", 1))));
    assertFalse(GraphTrace.validatePrefix("dfs", board, List.of(a("visit", 0), a("visit", 3))));
    assertFalse(GraphTrace.validatePrefix("dfs", board, List.of(a("visit", 0), a("backtrack", 0))));
    assertFalse(GraphTrace.validatePrefix("dfs", board, List.of(a("visit", 0), a("visit", 1), a("backtrack", 1))));
    assertFalse(GraphTrace.validatePrefix("dfs", board, List.of(a("visit", 0), a("visit", 1), a("visit", 0))));
    assertFalse(GraphTrace.validatePrefix("dfs", board,
        List.of(a("visit", 0), a("visit", 1), a("visit", 3), a("backtrack", 1))));
    assertFalse(GraphTrace.verifies("dfs", board, leftFirst.subList(0, leftFirst.size() - 1)));
    assertFalse(GraphTrace.verifies("dfs", preset, leftFirst));
  }

  @Test void generatedManualDfsAlwaysHasAnotherBranchAtA() {
    for (int level : List.of(1, 2)) {
      for (int sample = 0; sample < 120; sample++) {
        var board = GraphTrace.generate("dfs", level, true);
        assertTrue(GraphTrace.validBoard("dfs", board));
        assertEquals(GraphTrace.board("dfs", level).edges().size(), board.edges().size());
        var fromA = board.edges().stream().filter(edge -> edge.from() == 0).toList();
        assertTrue(fromA.size() >= 2);
        assertTrue(fromA.stream().anyMatch(edge -> board.edges().stream()
            .filter(other -> other.from() == edge.to() || other.to() == edge.to()).count() == 1));
      }
    }
  }

  @Test void versionedDfsUsesLifoAndOnlyVisitsEachVertexOnceInACycle() {
    var edges = List.of(new GraphTrace.Edge(0, 1, 1), new GraphTrace.Edge(0, 2, 1),
        new GraphTrace.Edge(1, 2, 1), new GraphTrace.Edge(2, 3, 1));
    var manual = new GraphTrace.Board(edges, 0, true, null, GraphTrace.DFS_STACK_VERSION);
    var automatic = new GraphTrace.Board(edges, 0, false, null, GraphTrace.DFS_STACK_VERSION);
    var moves = List.of(a("visit", 0), a("push", 2), a("push", 1), a("visit", 1),
        a("push", 2), a("visit", 2), a("push", 3), a("visit", 3));
    for (int i = 0; i <= moves.size(); i++)
      assertTrue(GraphTrace.validatePrefix("dfs", manual, moves.subList(0, i)), "prefix " + i);
    assertTrue(GraphTrace.verifies("dfs", manual, moves));
    assertTrue(GraphTrace.verifies("dfs", automatic, moves.stream().filter(step -> step.action().equals("visit")).toList()));
    assertFalse(GraphTrace.verifies("dfs", manual, moves.subList(0, moves.size() - 1)));
    assertFalse(GraphTrace.validatePrefix("dfs", manual, List.of(a("visit", 0), a("push", 2), a("visit", 2))));
    assertFalse(GraphTrace.validatePrefix("dfs", manual, List.of(a("visit", 0), a("push", 2), a("push", 1), a("visit", 2))));
    assertFalse(GraphTrace.validatePrefix("dfs", manual, List.of(a("visit", 0), a("backtrack", 0))));
    assertFalse(GraphTrace.validatePrefix("dfs", automatic, List.of(a("visit", 0), a("push", 2))));
  }

  @Test void pathDfsStackRequiresFinishingTheCurrentBranch() {
    var edges = List.of(new GraphTrace.Edge(0, 1, 1), new GraphTrace.Edge(0, 2, 1), new GraphTrace.Edge(1, 3, 1));
    for (boolean manual : new boolean[] {false, true}) {
      var board = new GraphTrace.Board(edges, 0, manual, null, GraphTrace.DFS_PATH_STACK_VERSION);
      var moves = List.of(a("visit", 0), a("visit", 1), a("visit", 3),
          a("backtrack", 3), a("backtrack", 1), a("visit", 2));
      assertTrue(GraphTrace.verifies("dfs", board, moves));
      assertFalse(GraphTrace.validatePrefix("dfs", board,
          List.of(a("visit", 0), a("visit", 1), a("backtrack", 1))));
      assertFalse(GraphTrace.validatePrefix("dfs", board,
          List.of(a("visit", 0), a("visit", 1), a("visit", 2))));
    }
  }

  @Test void uniqueDfsStackLeavesAlreadyDiscoveredNeighborsInTheirOriginalPositions() {
    var edges = List.of(new GraphTrace.Edge(0, 1, 1), new GraphTrace.Edge(0, 2, 1),
        new GraphTrace.Edge(1, 2, 1), new GraphTrace.Edge(1, 3, 1), new GraphTrace.Edge(2, 4, 1));
    var manual = new GraphTrace.Board(edges, 0, true, null, GraphTrace.DFS_UNIQUE_STACK_VERSION);
    var automatic = new GraphTrace.Board(edges, 0, false, null, GraphTrace.DFS_UNIQUE_STACK_VERSION);
    var afterB = List.of(a("visit", 0), a("push", 2), a("push", 1), a("visit", 1));
    var moves = new ArrayList<>(afterB);
    moves.addAll(List.of(a("push", 3), a("visit", 3), a("visit", 2), a("push", 4), a("visit", 4)));
    for (int i = 0; i <= moves.size(); i++)
      assertTrue(GraphTrace.validatePrefix("dfs", manual, moves.subList(0, i)), "prefix " + i);
    assertTrue(GraphTrace.verifies("dfs", manual, moves));
    assertTrue(GraphTrace.verifies("dfs", automatic, moves.stream().filter(step -> step.action().equals("visit")).toList()));
    var duplicate = new ArrayList<>(afterB);
    duplicate.add(a("push", 2));
    assertFalse(GraphTrace.validatePrefix("dfs", manual, duplicate));
    var wrongTop = new ArrayList<>(afterB);
    wrongTop.addAll(List.of(a("push", 3), a("visit", 2)));
    assertFalse(GraphTrace.validatePrefix("dfs", manual, wrongTop));
    assertFalse(GraphTrace.validatePrefix("dfs", automatic, List.of(a("visit", 0), a("visit", 1), a("visit", 2))));
    assertFalse(GraphTrace.validBoard("bfs", manual));
  }

  @Test void overBudgetRoadsAreValidDraftsButCannotFinish() {
    var board = GraphTrace.board("graph-basics", 0);
    var draft = List.of(a("build", 6), a("build", 0), a("build", 2), a("build", 5), a("build", 9));
    assertTrue(GraphTrace.validatePrefix("graph-basics", board, draft));
    assertFalse(GraphTrace.verifies("graph-basics", board, draft));
    assertTrue(GraphTrace.verifies("graph-basics", board, draft.subList(1, draft.size())));
    assertFalse(GraphTrace.validatePrefix("graph-basics", board, List.of(a("build", 6), a("build", 6))));
  }

  @Test void generatedHardDijkstraHasAStrictlyCheaperIndirectRoute() {
    for (int sample = 0; sample < 250; sample++) {
      var board = GraphTrace.generate("dijkstra", 2);
      assertTrue(GraphTrace.validBoard("dijkstra", board));
      assertEquals(10, board.edges().size());
      int[] distance = new int[7];
      Arrays.fill(distance, 1000);
      distance[0] = 0;
      int direct = 1000;
      for (int pass = 0; pass < distance.length - 1; pass++) {
        for (var edge : board.edges()) {
          int from = edge.from(), to = edge.to(), weight = edge.weight();
          if (from == 0 && to == 6) {
            direct = weight;
            continue;
          }
          distance[to] = Math.min(distance[to], distance[from] + weight);
          distance[from] = Math.min(distance[from], distance[to] + weight);
        }
      }
      assertTrue(distance[6] < direct, "G must have a strictly cheaper route with an intermediate vertex: " + board);
    }
  }

  @Test void freshDijkstraBoardsKeepAllWeightsInRangeAtEveryDifficulty() {
    for (int level = 0; level < 3; level++) {
      var preset = GraphTrace.board("dijkstra", level);
      assertTrue(preset.edges().stream().allMatch(edge -> edge.weight() >= 1 && edge.weight() <= 9));
      for (int sample = 0; sample < 250; sample++) {
        var board = GraphTrace.generate("dijkstra", level);
        var numberLine = new GraphTrace.Board(board.edges(), board.budget(), false, null, null, level == 2);
        assertTrue(GraphTrace.validBoard("dijkstra", numberLine), board::toString);
        assertEquals(preset.edges().size(), board.edges().size());
      }
    }
    var legacy = GraphTrace.legacyDijkstraHardBoard();
    assertTrue(GraphTrace.validBoard("dijkstra", legacy));
    assertFalse(GraphTrace.validBoard("dijkstra", new GraphTrace.Board(legacy.edges(), 0, false, null, null, true)));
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
