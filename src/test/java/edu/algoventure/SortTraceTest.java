package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class SortTraceTest {
  private static final List<Integer> DECK = List.of(3, 1, 2);

  @Test void selectionRequiresMinimumOfUnsortedSuffix() {
    assertTrue(verifies("selection", move("select", 1), move("select", 2)));
    assertFalse(verifies("selection", move("select", 2), move("select", 1)));
    assertFalse(verifies("selection", move("select", 1)));
  }

  @Test void insertionReplaysHeldCardAndRequiredShifts() {
    assertTrue(verifies("insertion", move("lift", 1), move("shift", 0), move("insert", 1),
        move("lift", 2), move("shift", 0), move("insert", 2)));
    assertFalse(verifies("insertion", move("lift", 1), move("insert", 1), move("lift", 2), move("insert", 2)));
  }

  @Test void quickValidatesEveryPartitionIncludingDuplicates() {
    assertTrue(verifies("quick", move("pivot", 2), move("small", 1), move("large", 0)));
    assertTrue(SortTrace.verifies("quick", List.of(4, 4, 2), List.of(move("pivot", 0), move("equal", 1), move("small", 2))));
    assertFalse(verifies("quick", move("pivot", 0), move("small", 1), move("small", 2)));
    assertFalse(verifies("quick", move("pivot", 2), move("large", 1), move("small", 0)));
  }

  @Test void mergeRequiresBothSplitAndLegalHeadsAtEachDepth() {
    var split = List.of(split(0, 1), split(1, 2), split(2, 2), split(1, 3), split(2, 4));
    var trace = new ArrayList<>(split);
    trace.addAll(List.of(merge(1, 2), merge(2, 2), merge(1, 0), merge(2, 0), merge(0, 0)));
    assertTrue(SortTrace.verifies("merge", DECK, trace));
    trace.set(7, merge(0, 0));
    assertFalse(SortTrace.verifies("merge", DECK, trace));
    assertFalse(SortTrace.verifies("merge", DECK, split));
  }

  private boolean verifies(String lesson, GameplayActionRequest... actions) {
    return SortTrace.verifies(lesson, DECK, List.of(actions));
  }

  private GameplayActionRequest move(String action, int id) { return new GameplayActionRequest(action, id); }
  private GameplayActionRequest split(int id, int group) { return new GameplayActionRequest("split", id, group); }
  private GameplayActionRequest merge(int id, int group) { return new GameplayActionRequest("merge", id, group); }
}
