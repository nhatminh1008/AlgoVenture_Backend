package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkedStructureTraceTest {
  @Test void insertionRequiresPreservingExistingReachableNodes() {
    var place = step("place", 2, 0);
    var connectNew = step("connect", 2, 8);
    var connectHead = step("connect", 0, 2);
    assertTrue(LinkedStructureTrace.verifies("linked-insertion", 1, List.of(place, connectNew, connectHead)));
    assertFalse(LinkedStructureTrace.verifies("linked-insertion", 1, List.of(place, connectHead, connectNew)));
  }

  @Test void deletionRequiresBypassingBeforeDiscarding() {
    var bypass = step("connect", 0, 1);
    var discard = step("discard", 8, null);
    assertTrue(LinkedStructureTrace.verifies("linked-deletion", 1, List.of(bypass, discard)));
    assertFalse(LinkedStructureTrace.verifies("linked-deletion", 1, List.of(discard, bypass)));
    assertFalse(LinkedStructureTrace.verifies("linked-deletion", 1, List.of(bypass)));
  }

  @Test void reversalRequiresEveryLinkAndNewHead() {
    var links = List.of(step("head", 6, null), step("link", 8, 0), step("link", 3, 8), step("link", 6, 3));
    assertTrue(LinkedStructureTrace.verifies("linked-reversal", 1, links));
    assertFalse(LinkedStructureTrace.verifies("linked-reversal", 1,
        List.of(step("head", 8, null), step("link", 8, 0), step("link", 3, 8), step("link", 6, 3))));
  }

  private GameplayActionRequest step(String action, int index, Integer target) {
    return new GameplayActionRequest(action, index, target);
  }
}
