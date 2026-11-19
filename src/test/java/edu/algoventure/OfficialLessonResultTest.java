package edu.algoventure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.OfficialLessonResult;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OfficialLessonResultTest {
  private final ObjectMapper json = new ObjectMapper();

  @Test void lessonMetricsUseSameStarRule() {
    assertEquals(new OfficialLessonResult.Value(750, 0), grade("selection", 3, 8, 0, 0));
    assertEquals(new OfficialLessonResult.Value(450, 3), grade("merge", 5, 2, 0, 0));
    var quick = OfficialLessonResult.grade("quick", GameDifficulty.HARD, json.valueToTree(Map.of("input", List.of(2, 1, 3))),
        List.of(new GameplayActionRequest("pivot", 0), new GameplayActionRequest("small", 1)), 1, 0, 0, 300);
    assertEquals(new OfficialLessonResult.Value(375, 3), quick);
    assertEquals(new OfficialLessonResult.Value(100, 2), grade("linear", 7, 3, 0, 0));
    assertEquals(new OfficialLessonResult.Value(280, 3), grade("binary", 7, 2, 0, 0));
    assertEquals(new OfficialLessonResult.Value(450, 1), grade("queue-peek", 5, 2, 0, 120001));
    assertEquals(new OfficialLessonResult.Value(950, 0), grade("bst-search", 8, 8, 2, 0));
    assertEquals(new OfficialLessonResult.Value(700, 0), grade("tree-bfs", 15, 5, 0, 0));
    assertEquals(new OfficialLessonResult.Value(500, 0), grade("dfs", 5, 3, 0, 240001));
    assertEquals(new OfficialLessonResult.Value(925, 1), grade("dijkstra", 5, 3, 0, 120000));
    assertEquals(new OfficialLessonResult.Value(null, 1), grade("matrix-bfs", 8, 0, 0, 250000));
    assertEquals(new OfficialLessonResult.Value(null, 2), grade("matrix", 8, 3, 0, 0));
    assertEquals(new OfficialLessonResult.Value(null, 1), grade("matrix-dfs", 8, 4, 0, 0));
    assertEquals(new OfficialLessonResult.Value(null, 0), grade("linked-traversal", 8, 4, 0, 240000));
    assertEquals(new OfficialLessonResult.Value(null, 2), grade("bubble", 7, 0, 0, 120000));
    assertEquals(new OfficialLessonResult.Value(null, 1), grade("graph-basics", 7, 0, 0, 240001));
  }

  @Test void timingIncludesEveryMistakeAndTheExactStarBoundaries() {
    long limit = 300_000;
    assertEquals(3, LessonTiming.stars(60_000, limit, 0));
    assertEquals(2, LessonTiming.stars(60_001, limit, 0));
    assertEquals(2, LessonTiming.stars(150_000, limit, 0));
    assertEquals(1, LessonTiming.stars(150_001, limit, 0));
    assertEquals(0, LessonTiming.stars(300_000, limit, 0));
    assertEquals(3, LessonTiming.stars(45_000, limit, 1));
    assertEquals(2, LessonTiming.stars(45_001, limit, 1));
    assertEquals(3, LessonTiming.stars(15_000, limit, 2));
    assertEquals(2, LessonTiming.stars(45_000, limit, 3));
    assertEquals(1, LessonTiming.stars(74_999, limit, 4));
    assertEquals(0, LessonTiming.stars(75_000, limit, 4));
    assertEquals(0, LessonTiming.stars(0, limit, 5));
    assertEquals(2, LessonTiming.stars(35_000, 100_000, 2));
  }

  private OfficialLessonResult.Value grade(String lesson, int moves, int errors, int roundErrors, long elapsed) {
    JsonNode deck = json.valueToTree(Map.of("sizes", List.of(3, 5, 7)));
    var actions = Collections.nCopies(moves, new GameplayActionRequest("visit", 0));
    return OfficialLessonResult.grade(lesson, GameDifficulty.HARD, deck, actions, errors, roundErrors, elapsed, 300);
  }
}
