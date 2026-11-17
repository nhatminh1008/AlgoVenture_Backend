package edu.algoventure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.OfficialLessonResult;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OfficialLessonResultTest {
  private final ObjectMapper json = new ObjectMapper();
  private static final List<Integer> STARS = List.of(100, 300, 450);

  @Test void eachFormulaKeepsItsOwnMetricsAndStarRule() {
    assertEquals(new OfficialLessonResult.Value(750, 3), grade("selection", 3, 8, 0, 0));
    assertEquals(new OfficialLessonResult.Value(450, 3), grade("merge", 5, 2, 0, 0));
    var quick = OfficialLessonResult.grade("quick", GameDifficulty.HARD, json.valueToTree(Map.of("input", List.of(2, 1, 3))),
        List.of(new GameplayActionRequest("pivot", 0), new GameplayActionRequest("small", 1)), 1, 0, 0, 300, STARS);
    assertEquals(new OfficialLessonResult.Value(375, 2), quick);
    assertEquals(new OfficialLessonResult.Value(100, 1), grade("linear", 7, 3, 0, 0));
    assertEquals(new OfficialLessonResult.Value(280, 1), grade("binary", 7, 2, 0, 0));
    assertEquals(new OfficialLessonResult.Value(450, 2), grade("queue-peek", 5, 2, 0, 120001));
    assertEquals(new OfficialLessonResult.Value(950, 3), grade("bst-search", 8, 8, 2, 0));
    assertEquals(new OfficialLessonResult.Value(700, 3), grade("tree-bfs", 15, 5, 0, 0));
    assertEquals(new OfficialLessonResult.Value(500, 1), grade("dfs", 5, 3, 0, 240001));
    assertEquals(new OfficialLessonResult.Value(925, 3), grade("dijkstra", 5, 3, 0, 120000));
    assertEquals(new OfficialLessonResult.Value(null, 3), grade("matrix-bfs", 8, 0, 0, 250000));
    assertEquals(new OfficialLessonResult.Value(null, 2), grade("matrix", 8, 3, 0, 0));
    assertEquals(new OfficialLessonResult.Value(null, 1), grade("matrix-dfs", 8, 4, 0, 0));
    assertEquals(new OfficialLessonResult.Value(null, 2), grade("linked-traversal", 8, 4, 0, 240000));
    assertEquals(new OfficialLessonResult.Value(null, 3), grade("bubble", 7, 0, 0, 120000));
    assertEquals(new OfficialLessonResult.Value(null, 1), grade("graph-basics", 7, 0, 0, 240001));
  }

  private OfficialLessonResult.Value grade(String lesson, int moves, int errors, int roundErrors, long elapsed) {
    JsonNode deck = json.valueToTree(Map.of("sizes", List.of(3, 5, 7)));
    var actions = Collections.nCopies(moves, new GameplayActionRequest("visit", 0));
    return OfficialLessonResult.grade(lesson, GameDifficulty.HARD, deck, actions, errors, roundErrors, elapsed, 300, STARS);
  }
}
