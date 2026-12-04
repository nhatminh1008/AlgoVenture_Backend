package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.service.impl.GameplayObservationEvaluator;
import edu.algoventure.domain.game.GraphTrace;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class GameplayObservationEvaluatorTest {
  final ObjectMapper json = new ObjectMapper();
  final GameplayObservationEvaluator evaluator = new GameplayObservationEvaluator(json);

  @ParameterizedTest(name = "{0}: wrong, retry, legal action")
  @MethodSource("edu.algoventure.GameplayObservationCases#all")
  void all33LessonsGradeIndependentlyOfClientClaims(GameplayObservationCases.Case c) {
    var session = evaluator.start(c.lesson(), 1, c.input(), false);
    var wrong = session.evaluate(event(c.action(), -1, c.target(), "accepted"));
    assertEquals(true, wrong.get("serverVerified"), c.lesson());
    assertEquals(false, wrong.get("correct"), c.lesson());
    assertEquals(true, wrong.get("firstResponse"));
    assertEquals(false, wrong.get("inputVerified"));
    assertEquals("validated_client_snapshot", wrong.get("inputProvenance"));
    var retry = session.evaluate(event(c.action(), 125, c.target(), "accepted"));
    assertEquals(false, retry.get("correct"));
    assertEquals(false, retry.get("firstResponse"));
    assertEquals(wrong.get("questionId"), retry.get("questionId"));
    var right = session.evaluate(event(c.action(), c.index(), c.target(), "rejected"));
    assertEquals(true, right.get("correct"), c.lesson() + ": " + right);
    assertEquals(false, right.get("firstResponse"));
    assertEquals(false, right.get("clientOutcomeMatches"));
    assertEquals(wrong.get("questionId"), right.get("questionId"));
    assertEquals(c.lesson() + ".next_action.v1", right.get("kcId"));
    assertEquals("game-state-v1", right.get("encodingVersion"));
    assertEquals("next_action", right.get("predictionTarget"));
    assertEquals(List.of(), right.get("acceptedActions"));
    assertNotNull(right.get("inputSnapshot"));
    var next = session.evaluate(event(c.action(), 125, c.target(), "rejected"));
    assertNotEquals(right.get("questionId"), next.get("questionId"));
    assertEquals(true, next.get("firstResponse"));
  }

  @Test void undoRestoresQuestionWithoutCreatingASecondFirstResponse() throws Exception {
    var session = evaluator.start("quick", 1, json.readTree("{\"input\":[3,1,2]}"), false);
    var first = session.evaluate(event("pivot", 2, null, "accepted"));
    var undo = session.evaluate(event("pivot", 2, null, "undone"));
    assertEquals(false, undo.get("serverVerified"));
    assertEquals(true, undo.get("stateChanged"));
    var retry = session.evaluate(event("pivot", 2, null, "accepted"));
    assertEquals(first.get("questionId"), retry.get("questionId"));
    assertEquals(false, retry.get("firstResponse"));
    var merge = evaluator.start("merge", 1, json.readTree("{\"input\":[3,1,2]}"), false);
    var split = merge.evaluate(event("split", 0, 1, "accepted"));
    assertEquals(true, merge.evaluate(event("split", 0, 0, "undone")).get("stateChanged"));
    assertEquals(split.get("questionId"), merge.evaluate(event("split", 0, 1, "accepted")).get("questionId"));
  }

  @Test void combinedQueueQuestionMatchesTrainingCatalogAfterInspectingAnOddFront() throws Exception {
    var input = json.readTree("{\"input\":[1,2,4,3,5,6,7,8],\"difficulty\":\"hard\"}");
    var session = evaluator.start("queue-mixed", 1, input, true);
    var beforeRead = session.evaluate(event("peek", 0, null, "accepted"));
    assertEquals(true, beforeRead.get("correct"));
    var mistakenRemoval = session.evaluate(event("dequeue", 0, null, "accepted"));
    assertEquals(false, mistakenRemoval.get("correct"));
    assertEquals(true, mistakenRemoval.get("firstResponse"));
    assertEquals("game-state-v1:4745299103351a8b5dcc11025e21a8edd91bb9037baa801515a2de4e83d8bc93",
        mistakenRemoval.get("questionId"));
    var retry = session.evaluate(event("enqueue", 5, null, "accepted"));
    assertEquals(true, retry.get("correct"));
    assertEquals(false, retry.get("firstResponse"));
    assertEquals(true, session.evaluate(event("dequeue", 0, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("dequeue", 1, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("peek", 2, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("dequeue", 2, null, "accepted")).get("correct"));
  }

  @Test void dijkstraReplaysDropsComparisonsAndTheExactHardPredecessor() throws Exception {
    var input = json.readTree("""
        {"budget":0,"dijkstraTraceBack":true,"edges":[{"from":0,"to":1,"weight":8},{"from":0,"to":2,"weight":9},
        {"from":1,"to":6,"weight":9},{"from":2,"to":6,"weight":8}]}
        """);
    var session = evaluator.start("dijkstra", 1, input, true);
    assertEquals(true, session.evaluate(event("settle", 0, null, "accepted")).get("correct"));
    assertEquals(false, session.evaluate(event("drop-distance", 1, 7, "accepted")).get("correct"));
    assertEquals(false, session.evaluate(event("update-distance", 1, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("drop-distance", 1, 8, "accepted")).get("correct"));
    assertEquals(false, session.evaluate(event("keep-distance", 1, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("update-distance", 1, null, "accepted")).get("correct"));
    assertEquals(false, session.evaluate(event("settle", 1, null, "accepted")).get("correct"));

    for (var action : List.of(new GameplayActionRequest("drop-distance", 2, 9),
        new GameplayActionRequest("update-distance", 2), new GameplayActionRequest("settle", 1),
        new GameplayActionRequest("drop-distance", 6, 17), new GameplayActionRequest("update-distance", 6),
        new GameplayActionRequest("settle", 2), new GameplayActionRequest("drop-distance", 6, 17))) {
      var grade = session.evaluate(event(action.action(), action.index(), action.target(), "accepted"));
      assertEquals(true, grade.get("correct"), action.toString());
      if (!"settle".equals(action.action())) assertEquals(false, grade.get("countsAsMove"));
    }
    assertEquals(false, session.evaluate(event("update-distance", 6, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("keep-distance", 6, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("settle", 6, null, "accepted")).get("correct"));
    var completed = event(null, null, null, null);
    completed.setKind("completed");
    assertEquals(false, session.evaluate(completed).get("completionVerified"));
    assertEquals(false, session.evaluate(event("trace-parent", 2, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("trace-parent", 1, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("trace-parent", 0, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(completed).get("completionVerified"));
  }

  @Test void localHardDijkstraAcceptsTheNumberLineWithoutManualTraceBack() {
    var preset = GraphTrace.board("dijkstra", 2);
    var input = json.valueToTree(new GraphTrace.Board(preset.edges(), 0, false, null, null, false));
    var session = evaluator.start("dijkstra", 1, input, false);
    assertEquals(true, session.evaluate(event("settle", 0, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("drop-distance", 6, 9, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("update-distance", 6, null, "accepted")).get("correct"));
  }

  @Test void legacyDijkstraHardSnapshotStillAcceptsItsOriginalSettleProof() {
    var input = json.valueToTree(GraphTrace.legacyDijkstraHardBoard());
    for (boolean issued : List.of(false, true)) {
      var session = evaluator.start("dijkstra", 1, input, issued);
      for (int vertex : List.of(0, 2, 1, 4, 5, 6))
        assertEquals(true, session.evaluate(event("settle", vertex, null, "accepted")).get("correct"));
      var completed = event(null, null, null, null);
      completed.setKind("completed");
      assertEquals(true, session.evaluate(completed).get("completionVerified"));
    }
  }

  @Test void missingInvalidAndPausedInputsRemainRawButNotTrainingEvidence() throws Exception {
    for (var input : List.of(json.readTree("{}"), json.readTree("{\"values\":[3,1],\"target\":1}"))) {
      var result = evaluator.start("binary", 1, input, false).evaluate(event("choose-middle", 0, null, "accepted"));
      assertEquals(false, result.get("serverVerified"));
      assertEquals("unverified_client_snapshot", result.get("inputProvenance"));
      assertFalse(result.containsKey("correct"));
    }
    var session = evaluator.start("linear", 1, json.readTree("{\"values\":[1,3],\"target\":3}"), true);
    var pause = event(null, null, null, null); pause.setKind("pause"); session.evaluate(pause);
    assertEquals("action_while_paused", session.evaluate(event("scan", 0, null, "accepted")).get("reason"));
    pause.setKind("resume"); session.evaluate(pause);
    var result = session.evaluate(event("scan", 0, null, "accepted"));
    assertEquals(true, result.get("correct"));
    assertEquals(true, result.get("inputVerified"));
    assertEquals("server_challenge", result.get("inputProvenance"));
  }

  @Test void nonLastQuickMergeAndRoadUndoKeepLaterIndependentActions() throws Exception {
    var quick = evaluator.start("quick", 1, json.readTree("{\"input\":[4,1,3,2]}"), false);
    quick.evaluate(event("pivot", 3, null, "accepted"));
    quick.evaluate(event("large", 0, null, "accepted"));
    quick.evaluate(event("small", 1, null, "accepted"));
    assertEquals(true, quick.evaluate(event("large", 0, null, "undone")).get("stateChanged"));
    var restored = quick.evaluate(event("large", 0, null, "accepted"));
    assertEquals(true, restored.get("correct"));
    assertEquals(2, ((List<?>) restored.get("acceptedActions")).size());
    var merge = evaluator.start("merge", 1, json.readTree("{\"input\":[3,1,2]}"), false);
    merge.evaluate(event("split", 0, 1, "accepted"));
    merge.evaluate(event("split", 1, 2, "accepted"));
    assertEquals(true, merge.evaluate(event("split", 0, 0, "undone")).get("stateChanged"));
    assertEquals(true, merge.evaluate(event("split", 0, 1, "accepted")).get("correct"));
    var roads = evaluator.start("graph-basics", 1, json.valueToTree(GraphTrace.board("graph-basics", 0)), false);
    roads.evaluate(event("build", 0, null, "accepted"));
    roads.evaluate(event("build", 2, null, "accepted"));
    assertEquals(true, roads.evaluate(event("build", 0, null, "undone")).get("stateChanged"));
    var rebuilt = roads.evaluate(event("build", 0, null, "accepted"));
    assertEquals(true, rebuilt.get("correct"));
    assertEquals(1, ((List<?>) rebuilt.get("acceptedActions")).size());
  }

  @Test void questionHashIsCanonicalAndDoesNotUseCurrentOrFutureAnswer() throws Exception {
    var a = json.readTree("{\"target\":3,\"values\":[1,3]}");
    var b = json.readTree("{\"values\":[1,3],\"target\":3}");
    assertEquals(evaluator.questionId("linear", 1, a, List.of()), evaluator.questionId("linear", 1, b, List.of()));
    assertNotEquals(evaluator.questionId("linear", 1, a, List.of()),
        evaluator.questionId("linear", 1, b, List.of(new GameplayActionRequest("scan", 0))));
    var wrong = evaluator.start("linear", 1, a, false).evaluate(event("scan", 1, null, "accepted"));
    var correct = evaluator.start("linear", 1, b, false).evaluate(event("scan", 0, null, "rejected"));
    assertEquals(wrong.get("questionId"), correct.get("questionId"));
  }

  @Test void contradictoryIssuedBoardRemainsUngradedInsteadOfClaimingIssuedCorrectness() throws Exception {
    var session = evaluator.start("selection", 1, json.readTree("{\"input\":[3,1,2]}"), true);
    session.checkReportedInput(json.readTree("{\"input\":[3,2,1]}"));
    var result = session.evaluate(event("select", 1, null, "accepted"));
    assertEquals(false, result.get("serverVerified"));
    assertEquals("reported_state_differs_from_server_challenge", result.get("reason"));
    assertFalse(result.containsKey("correct"));
  }

  @Test void treeRemovalAndRoundChangesReplayActualGestures() throws Exception {
    var input = json.readTree("{\"rounds\":[{\"nodes\":{\"0\":50,\"1\":25,\"2\":75},\"tasks\":[],\"layoutSlots\":[0,1,2]}]}");
    var session = evaluator.start("tree-basics", 1, input, false);
    assertEquals(true, session.evaluate(event("node", 0, 50, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("node", 1, 25, "accepted")).get("correct"));
    var remove = session.evaluate(event("remove", 0, null, "accepted"));
    assertEquals("remove_control", remove.get("reason"));
    assertEquals(false, remove.get("serverVerified"));
    assertEquals(true, session.evaluate(event("node", 0, 25, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("node", 2, 50, "accepted")).get("correct"));
  }

  @Test void physicalDropTargetsAndLabelConceptAreIndependentlyChecked() throws Exception {
    var input = json.readTree("{\"input\":[3,1,2]}");
    var selection = evaluator.start("selection", 1, input, false);
    var drop = event("select", 1, null, "accepted");
    drop.setDetails(Map.of("target", json.valueToTree(2)));
    assertEquals(false, selection.evaluate(drop).get("correct"));
    drop.setDetails(Map.of("target", json.valueToTree(0)));
    assertEquals(true, selection.evaluate(drop).get("correct"));
    var explicitSelection = evaluator.start("selection", 1, input, false);
    assertEquals(false, explicitSelection.evaluate(event("select", 1, 2, "accepted")).get("correct"));
    assertEquals(true, explicitSelection.evaluate(event("select", 1, 0, "accepted")).get("correct"));
    var insertion = evaluator.start("insertion", 1, input, false);
    var lift = event("lift", 1, null, "accepted");
    lift.setDetails(Map.of("target", json.valueToTree(0)));
    assertEquals(false, insertion.evaluate(lift).get("correct"));
    lift.setDetails(Map.of("target", json.valueToTree(-1)));
    assertEquals(true, insertion.evaluate(lift).get("correct"));
    var shift = event("shift", 0, null, "accepted");
    shift.setDetails(Map.of("target", json.valueToTree(1)));
    assertEquals(true, insertion.evaluate(shift).get("correct"));
    var explicitInsertion = evaluator.start("insertion", 1, input, false);
    assertEquals(false, explicitInsertion.evaluate(event("lift", 1, 0, "accepted")).get("correct"));
    assertEquals(true, explicitInsertion.evaluate(event("lift", 1, -1, "accepted")).get("correct"));
    var linked = evaluator.start("linked-list", 2, json.readTree("{\"stage\":2}"), false);
    var label = event("label", 1, 0, "accepted");
    label.setDetails(Map.of("concept", json.valueToTree(2)));
    assertEquals(false, linked.evaluate(label).get("correct"));
    label.setDetails(Map.of("concept", json.valueToTree(1)));
    assertEquals(true, linked.evaluate(label).get("correct"));
    var merge = evaluator.start("merge", 1, input, false);
    var split = event("split", 0, 1, "accepted");
    split.setDetails(Map.of("slot", json.valueToTree(1)));
    assertEquals(false, merge.evaluate(split).get("correct"));
    split.setDetails(Map.of("slot", json.valueToTree(0)));
    assertEquals(true, merge.evaluate(split).get("correct"));
    merge.evaluate(event("split", 1, 2, "accepted"));
    merge.evaluate(event("split", 2, 2, "accepted"));
    merge.evaluate(event("split", 1, 3, "accepted"));
    merge.evaluate(event("split", 2, 4, "accepted"));
    var join = event("merge", 1, 2, "accepted");
    join.setDetails(Map.of("slot", json.valueToTree(1)));
    assertEquals(false, merge.evaluate(join).get("correct"));
    join.setDetails(Map.of("slot", json.valueToTree(0)));
    assertEquals(true, merge.evaluate(join).get("correct"));
  }

  @Test void drainPeekSeparatesReadsFromRemovalsAndPreservesVersionedLogs() {
    for (String lesson : List.of("stack-peek", "queue-peek")) {
      var input = List.of(5, 5, 8);
      boolean stack = lesson.startsWith("stack-");
      int first = stack ? input.size() - 1 : 0;
      String remove = stack ? "pop" : "dequeue";
      var end = event(null, null, null, null);
      end.setKind("completed");
      var v1 = json.valueToTree(Map.of("input", input, "collectionRulesVersion", 1));
      var old = evaluator.start(lesson, 1, v1, true);
      old.evaluate(event("peek", first, null, "accepted"));
      assertEquals(true, old.evaluate(end).get("completionVerified"));
      var v2 = json.valueToTree(Map.of("input", input, "collectionRulesVersion", 2));
      var session = evaluator.start(lesson, 1, v2, true);
      assertEquals(false, session.evaluate(event(remove, first, null, "rejected")).get("correct"));
      for (int i = 0; i < input.size(); i++) {
        int index = stack ? input.size() - 1 - i : i;
        assertEquals(true, session.evaluate(event("peek", index, null, "accepted")).get("correct"));
        assertEquals("repeated_read_control", session.evaluate(event("peek", index, null, "accepted")).get("reason"));
        assertNotEquals(true, session.evaluate(end).get("completionVerified"));
        assertEquals(true, session.evaluate(event(remove, index, null, "accepted")).get("correct"));
      }
      assertEquals(true, session.evaluate(end).get("completionVerified"));
      assertEquals("collection_already_completed", session.evaluate(event("peek", first, null, "accepted")).get("reason"));
      var mismatch = evaluator.start(lesson, 1, v2, true);
      mismatch.checkReportedInput(v1);
      assertEquals("reported_state_differs_from_server_challenge", mismatch.evaluate(event("peek", first, null, "accepted")).get("reason"));
    }
  }

  @Test void repeatedCollectionReadIsNotASecondQuestionAndChangedPresetIsUngraded() throws Exception {
    var session = evaluator.start("stack-peek", 1, json.readTree("{\"input\":[3,1,2]}"), false);
    assertEquals(true, session.evaluate(event("peek", 2, null, "accepted")).get("correct"));
    var again = session.evaluate(event("peek", 2, null, "accepted"));
    assertEquals("repeated_read_control", again.get("reason"));
    assertEquals(false, again.get("serverVerified"));
    assertEquals(true, session.evaluate(event("pop", 2, null, "accepted")).get("correct"));
    var changed = evaluator.start("linked-reversal", 1, json.readTree("{\"stage\":1,\"values\":[8,4,6]}"), false);
    assertEquals(false, changed.evaluate(event("link", 8, 0, "accepted")).get("serverVerified"));
    var binary = evaluator.start("binary", 1, json.readTree("{\"values\":[1,3,5],\"target\":5}"), false);
    assertEquals(false, binary.evaluate(event("reveal", 1, null, "accepted")).get("serverVerified"));
    var choice = binary.evaluate(event("choose-middle", 1, null, "accepted"));
    assertEquals(true, choice.get("correct"));
    assertEquals(true, choice.get("firstResponse"));
  }

  @Test void equalMatrixGeometryInANewStageStartsANewQuestion() throws Exception {
    var input = json.readTree("{\"rows\":2,\"columns\":2,\"stage\":2,\"phase\":\"traverse\",\"walls\":[false,false,false,false]}");
    var session = evaluator.start("matrix-bfs", 1, input, false);
    var previous = session.evaluate(event("select", 0, null, "accepted"));
    var next = input.deepCopy(); ((ObjectNode) next).put("stage", 3);
    var change = event(null, null, null, null); change.setKind("stage"); change.setInputSnapshot(next);
    session.evaluate(change);
    var first = session.evaluate(event("select", 0, null, "accepted"));
    assertEquals(true, first.get("correct"));
    assertEquals(true, first.get("firstResponse"));
    assertNotEquals(previous.get("questionId"), first.get("questionId"));
    assertEquals(3, ((JsonNode) first.get("inputSnapshot")).path("stage").asInt());
  }

  @Test void treeRetryStartsAtReportedRoundAndLaterStagesKeepItsPrefix() throws Exception {
    var deck = json.readTree("{\"breadthFirst\":true,\"flexibleWithinLevel\":true,\"sizes\":[3,5,7]}");
    var reported = deck.deepCopy(); ((ObjectNode) reported).put("roundIndex", 1);
    for (boolean issued : List.of(false, true)) {
      var session = evaluator.start("tree-bfs", 1, issued ? deck : reported, issued);
      if (issued) session.checkReportedInput(reported);
      for (int node = 0; node < 5; node++) assertEquals(true, session.evaluate(event("visit", node, 1, "accepted")).get("correct"));
      var stage = event(null, null, null, null); stage.setKind("stage");
      var third = reported.deepCopy(); ((ObjectNode) third).put("roundIndex", 2);
      stage.setInputSnapshot(third); session.evaluate(stage);
      var first = session.evaluate(event("visit", 0, 2, "accepted"));
      assertEquals(true, first.get("correct"));
      assertEquals(5, ((List<?>) first.get("acceptedActions")).size());
      for (int node = 1; node < 7; node++) assertEquals(true, session.evaluate(event("visit", node, 2, "accepted")).get("correct"));
      var end = event(null, null, null, null); end.setKind("completed");
      assertEquals(true, session.evaluate(end).get("completionVerified"));
    }
    var round = Map.of("nodes", Map.of("0", 50, "1", 25, "2", 75), "tasks", List.of(25), "layoutSlots", List.of(0, 1, 2));
    var work = json.valueToTree(Map.of("rounds", List.of(round, round, round), "roundIndex", 2));
    var session = evaluator.start("bst-search", 1, work, false);
    assertEquals("round_control", session.evaluate(event("round", 2, null, "accepted")).get("reason"));
    assertEquals(true, session.evaluate(event("visit", 0, null, "accepted")).get("correct"));
    assertEquals(true, session.evaluate(event("visit", 1, null, "accepted")).get("correct"));
    var end = event(null, null, null, null); end.setKind("completed");
    assertEquals(true, session.evaluate(end).get("completionVerified"));
  }

  static GameplayEventRequest event(String action, Integer index, Integer target, String outcome) {
    var e = new GameplayEventRequest();
    e.setEventId(UUID.randomUUID()); e.setSequence(1); e.setOccurredAt(Instant.parse("2026-11-14T00:00:00Z"));
    e.setKind("action"); e.setElapsedMs(100); e.setAction(action); e.setIndex(index); e.setTarget(target); e.setClientOutcome(outcome);
    return e;
  }
}
