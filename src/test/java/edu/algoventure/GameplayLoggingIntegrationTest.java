package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.domain.game.GraphTrace;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.LinkedStructureTrace;
import edu.algoventure.domain.game.TreeTraversalTrace;
import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.ClassroomService;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@Import({PersistenceFixture.class, ClassroomDeviceFixture.class})
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class GameplayLoggingIntegrationTest {
  @BeforeEach void openReplayDifficulties() {
    fixtures.update("UPDATE algorithms SET difficulty='Hard'");
  }
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PersistenceFixture fixtures;
  @Autowired AccountService accounts;
  @Autowired GameChallengeRepository challenges;
  @Autowired AssignmentService assignments;
  @Autowired ClassroomService classrooms;

  @Test void longAppendAndStaleRetryPreserveEveryEventAcrossBatchBoundaries() throws Exception {
    String token = register("long.append@example.test");
    var deck = json.readTree(mvc.perform(post("/api/game/me/search-challenges").header("Authorization", token)
        .param("lessonId", "linear").param("difficulty", "easy")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(deck.path("clientAttemptId").asText());
    var snapshot = json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    var body = payload("linear", snapshot, events);
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
    var first = read(token, id, "").path("events").get(0);
    for (int i = 0; i < 65; i++) {
      events.add(lifecycle(events.size() + 1, "pause"));
      events.add(lifecycle(events.size() + 1, "resume"));
    }
    events.add(lifecycle(events.size() + 1, "abandoned"));
    for (int retry = 0; retry < 2; retry++)
      upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(events.size()));
    body.put("events", events.subList(0, 65));
    upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(events.size()));
    var persisted = read(token, id, "").path("events");
    assertEquals(events.size(), persisted.size());
    assertEquals(first, persisted.get(0));
    for (int i = 0; i < events.size(); i++)
      assertEquals(events.get(i).get("eventId").toString(), persisted.get(i).path("event").path("eventId").asText());
    events.get(64).put("eventId", UUID.randomUUID());
    upload(token, id, body).andExpect(status().isConflict());
  }

  @Test void gameplayUploadCannotReuseBubbleIdEvenWhenLinkedToAnotherBoard() throws Exception {
    String token = register("bubble.conflict@example.test");
    var bubble = json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").header("Authorization", token)
        .param("difficulty", "easy")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(bubble.path("clientAttemptId").asText());
    var body = payload("linear", null, List.of(lifecycle(1, "started")));
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isConflict());
    body.put("serverChallengeId", UUID.randomUUID());
    upload(token, id, body).andExpect(status().isConflict());
    assertEquals(0, fixtures.scalar("select count(*) from learning_attempts where client_attempt_id=?",
        Integer.class, id.toString()));
  }

  @Test void timeoutOutcomeReplaysErrorsOnAnIssuedRetryAndKeepsEarlyExitSeparate() throws Exception {
    String token = register("replayed.timeout@example.test");
    JsonNode issued = json.readTree(mvc.perform(post("/api/game/me/search-challenges").header("Authorization", token)
        .param("lessonId", "linear").param("difficulty", "easy")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    UUID challenge = UUID.fromString(issued.path("clientAttemptId").asText());
    JsonNode snapshot = json.readTree(challenges.findById(challenge.toString()).orElseThrow().getInputJson());
    for (String terminal : List.of("timed_out", "abandoned")) {
      UUID retry = UUID.randomUUID();
      var events = new ArrayList<Map<String, Object>>();
      events.add(lifecycle(1, "started"));
      var body = payload("linear", snapshot, events);
      body.put("serverChallengeId", challenge);
      body.put("timingRulesVersion", 1);
      upload(token, retry, body).andExpect(status().isOk());
      for (int i = 0; i < 5; i++) events.add(action(events.size() + 1, "scan", 1, null, "accepted"));
      events.add(timedLifecycle(events.size() + 1, terminal, 0));
      upload(token, retry, body).andExpect(status().isOk());
      upload(token, retry, body).andExpect(status().isOk());
      var readback = read(token, retry, "");
      assertEquals(1, readback.path("metadata").path("timingRulesVersion").asInt());
      var outcome = readback.path("events").get(events.size() - 1).path("evaluation").path("attemptOutcome");
      assertEquals(terminal, outcome.path("status").asText());
      assertEquals("timed_out".equals(terminal), outcome.path("verified").asBoolean());
      assertEquals("timed_out".equals(terminal) ? "issued_timeout_replay" : "reported_abandonment", outcome.path("evidence").asText());
    }
  }

  @Test void generatedLinkedBoardsRetainTheExactNodesAndSupplyAtEveryStage() throws Exception {
    String token = register("generated.linked.boards@example.test");
    for (String lesson : List.of("linked-list", "linked-traversal", "linked-insertion", "linked-deletion", "linked-reversal")) {
      for (int stage = 1; stage <= 3; stage++) {
        var issued = json.readTree(mvc.perform(post("/api/game/me/linked-route-challenges")
            .header("Authorization", token).param("lessonId", lesson).param("stage", Integer.toString(stage))
            .param("randomInput", "true")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var row = challenges.findById(issued.path("clientAttemptId").asText()).orElseThrow();
        var deck = json.readTree(row.getInputJson());
        assertEquals(stage, deck.path("stage").asInt());
        assertEquals(deck.path("values"), issued.path("input"));
        assertEquals(deck.path("supply"), issued.path("supply"));
        var values = new ArrayList<Integer>();
        issued.path("input").forEach(value -> values.add(value.intValue()));
        var supply = new ArrayList<Integer>();
        issued.path("supply").forEach(value -> supply.add(value.intValue()));
        if (LinkedStructureTrace.supports(lesson))
          assertTrue(LinkedStructureTrace.validDeck(lesson, stage, new LinkedStructureTrace.Deck(values, supply)), lesson);
        else assertEquals(stage + 4, new HashSet<>(values).size());
      }
    }
  }

  @Test void unityGraphIssuesConnectedBoardsAtEveryDifficultyAndKeepsTheLayoutForReplay() throws Exception {
    String token = register("generated.graph.boards@example.test");
    for (String lesson : List.of("graph-basics", "bfs", "dfs", "dijkstra")) {
      for (int level = 0; level < 3; level++) {
        var issued = json.readTree(mvc.perform(post("/api/game/me/graph-challenges")
            .header("Authorization", token).param("lessonId", lesson).param("level", Integer.toString(level))
            .param("client", "unity").param("randomInput", "true")
            .param("dijkstraNumberLine", Boolean.toString("dijkstra".equals(lesson))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var row = challenges.findById(issued.path("clientAttemptId").asText()).orElseThrow();
        assertEquals(List.of("easy", "medium", "hard").get(level), row.getDifficulty());
        var board = json.readTree(row.getInputJson());
        assertEquals(board, issued.path("graph"));
        var parsed = json.treeToValue(board, GraphTrace.Board.class);
        assertTrue(GraphTrace.validBoard(lesson, parsed));
        assertEquals(GraphTrace.board(lesson, level).edges().size(), parsed.edges().size());
        if ("dijkstra".equals(lesson)) {
          assertEquals(level == 2, parsed.dijkstraTraceBack());
          assertTrue(parsed.edges().stream().allMatch(edge -> edge.weight() >= 1 && edge.weight() <= 9));
        }
        if ("graph-basics".equals(lesson)) {
          var reachable = new HashSet<Integer>();
          reachable.add(0);
          var actions = new ArrayList<edu.algoventure.dto.request.GameplayActionRequest>();
          int count = level + 5;
          while (reachable.size() < count) {
            var cheapest = parsed.edges().stream().filter(edge -> reachable.contains(edge.from()) != reachable.contains(edge.to()))
                .min(java.util.Comparator.comparingInt(GraphTrace.Edge::weight)).orElseThrow();
            actions.add(new edu.algoventure.dto.request.GameplayActionRequest("build",
                cheapest.to() * (cheapest.to() - 1) / 2 + cheapest.from()));
            reachable.add(cheapest.from());
            reachable.add(cheapest.to());
          }
          assertTrue(GraphTrace.verifies(lesson, parsed, actions), "The board can be completed within budget");
        }
      }
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void assignedDijkstraDeductsVerifiedMistakesOnceAcrossRepeatedUploads(boolean traceBack) throws Exception {
    String email = "assigned.dijkstra.number-line." + traceBack + "@example.test";
    String token = register(email);
    String learner = accounts.byEmail(email).id();
    String teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
    String classroom = classrooms.save(teacher, null,
        new SaveClassroomRequest("Dijkstra", "", ClassroomLevel.BASIC)).getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom, learner);
    String assignment = assignments.save(teacher, null, new SaveAssignmentRequest(classroom, "Dijkstra", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("dijkstra"),
        Map.of("dijkstra", new AssignmentLessonConfigRequest(80, GameDifficulty.HARD, null)))).getId();
    var request = post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "dijkstra").param("client", "unity").param("level", "2").param("randomInput", "true")
        .param("dijkstraNumberLine", "true").param("assignmentId", assignment);
    if (!traceBack) request.param("dijkstraTraceBack", "false");
    var issued = json.readTree(mvc.perform(request).andExpect(status().isCreated())
        .andExpect(jsonPath("$.timeLimitSeconds").value(80)).andReturn().getResponse().getContentAsString());
    var id = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = issued.path("graph");
    var board = json.treeToValue(input, GraphTrace.Board.class);
    assertEquals(traceBack, board.dijkstraTraceBack());
    fixtures.update("UPDATE game_challenges SET issued_at=issued_at-interval '10 seconds' WHERE id=?", id.toString());

    var events = new ArrayList<Map<String, Object>>();
    var proof = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    int[] distance = new int[7], parent = new int[7];
    boolean[] settled = new boolean[7];
    Arrays.fill(distance, Integer.MAX_VALUE);
    distance[0] = 0;
    boolean triedMistakes = false;
    while (!settled[6]) {
      int current = -1;
      for (int v = 0; v < 7; v++)
        if (!settled[v] && (current == -1 || distance[v] < distance[current])) current = v;
      assertNotEquals(Integer.MAX_VALUE, distance[current]);
      settled[current] = true;
      proof.add(Map.of("action", "settle", "index", current));
      events.add(action(events.size() + 1, "settle", current, null, "accepted"));
      if (current == 6) break;
      for (var edge : board.edges()) {
        int next = edge.from() == current ? edge.to() : edge.to() == current ? edge.from() : -1;
        if (next < 0 || settled[next]) continue;
        int trial = distance[current] + edge.weight();
        if (!triedMistakes) events.add(action(events.size() + 1, "drop-distance", next, trial - 1, "rejected"));
        events.add(action(events.size() + 1, "drop-distance", next, trial, "accepted"));
        if (!triedMistakes) events.add(action(events.size() + 1, "keep-distance", next, null, "rejected"));
        triedMistakes = true;
        boolean improves = trial < distance[next];
        events.add(action(events.size() + 1, improves ? "update-distance" : "keep-distance", next, null, "accepted"));
        if (improves) {
          distance[next] = trial;
          parent[next] = current;
        }
      }
    }
    int mistakes = 2;
    if (traceBack) {
      events.add(action(events.size() + 1, "trace-parent", 6, null, "rejected"));
      for (int vertex = 6; vertex != 0; vertex = parent[vertex])
        events.add(action(events.size() + 1, "trace-parent", parent[vertex], null, "accepted"));
      mistakes++;
    }
    var completed = timedLifecycle(events.size() + 1, "completed", 10_000);
    completed.put("elapsedMs", 10_000);
    int expected = LessonTiming.score(10_000, 80, mistakes);
    completed.put("clientTimeScore", expected);
    events.add(completed);

    var claim = Map.of("clientAttemptId", id, "assignmentId", assignment, "lessonId", "dijkstra", "stage", 1, "actions", proof);
    var report = payload("dijkstra", input, events.subList(0, 4));
    report.put("assignmentId", assignment);
    report.put("difficulty", "hard");
    report.put("serverChallengeId", id);
    report.put("source", "classroom");
    report.put("timingRulesVersion", 1);
    upload(token, id, report).andExpect(status().isOk());
    mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(claim))).andExpect(status().isServiceUnavailable());
    report.put("events", events);
    upload(token, id, report).andExpect(status().isOk());
    upload(token, id, report).andExpect(status().isOk());

    var rows = read(token, id, "").path("events");
    assertEquals(events.size(), rows.size());
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEarned(id, 3, expected);
    assertEquals(mistakes, fixtures.scalar("SELECT verified_errors FROM game_stage_scores WHERE client_attempt_id=?", Integer.class, id.toString()));
    assertEquals(proof.size(), fixtures.scalar("SELECT valid_moves FROM game_stage_scores WHERE client_attempt_id=?", Integer.class, id.toString()));
    for (int replay = 0; replay < 2; replay++)
      mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
          .content(json.writeValueAsString(claim))).andExpect(status().isOk())
          .andExpect(jsonPath("$.attemptScore.timeScore").value(expected));
    assertEquals(1, fixtures.scalar("SELECT count(*) FROM completion_records WHERE user_id=? AND assignment_id=? AND award_recorded",
        Integer.class, learner, assignment));
  }

  @ParameterizedTest
  @CsvSource({"1,medium", "2,hard"})
  void manualBfsPersistsQueueDecisionsAndVerifiedStageScore(int level, String difficulty) throws Exception {
    var token = register("manual.bfs." + difficulty + "@example.test");
    var issued = json.readTree(mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "bfs").param("client", "unity").param("level", Integer.toString(level))
        .param("randomInput", "true").param("manualDiscovery", "true")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    var id = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = issued.path("graph");
    assertTrue(input.path("manualDiscovery").asBoolean());
    assertEquals(input, json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson()));

    var board = json.treeToValue(input, GraphTrace.Board.class);
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    var discovered = new HashSet<Integer>();
    var queue = new ArrayDeque<Integer>();
    discovered.add(0);
    queue.add(0);
    while (!queue.isEmpty()) {
      int vertex = queue.removeFirst();
      events.add(action(events.size() + 1, "visit", vertex, null, "accepted"));
      if (vertex == 0) events.add(action(events.size() + 1, "enqueue", 0, null, "rejected"));
      var neighbors = board.edges().stream().filter(edge -> edge.from() == vertex || edge.to() == vertex)
          .map(edge -> edge.from() == vertex ? edge.to() : edge.from()).sorted(Comparator.reverseOrder()).toList();
      for (int neighbor : neighbors) {
        if (!discovered.add(neighbor)) continue;
        queue.addLast(neighbor);
        events.add(action(events.size() + 1, "enqueue", neighbor, null, "accepted"));
      }
    }
    events.add(timedLifecycle(events.size() + 1, "completed", 0));
    var body = payload("bfs", input, events);
    body.put("timingRulesVersion", 1);
    body.put("difficulty", difficulty);
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isOk());

    var rows = read(token, id, "").path("events");
    for (int index = 1; index < rows.size() - 1; index++) {
      var evaluation = rows.get(index).path("evaluation");
      assertTrue(evaluation.path("inputVerified").asBoolean());
      assertTrue(evaluation.path("clientOutcomeMatches").asBoolean());
      assertEquals(index != 2, evaluation.path("correct").asBoolean());
    }
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEquals("issued_completion_replay", rows.get(rows.size() - 1).path("evaluation").path("attemptOutcome").path("evidence").asText());
    assertEarned(id, level + 1, 950);
  }

  @ParameterizedTest
  @CsvSource({"1,medium", "2,hard"})
  void manualDfsPersistsBacktracksAndVerifiedStageScore(int level, String difficulty) throws Exception {
    var token = register("manual.dfs." + difficulty + "@example.test");
    var issued = json.readTree(mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "dfs").param("client", "unity").param("level", Integer.toString(level))
        .param("randomInput", "true").param("manualDiscovery", "true")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    var id = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = issued.path("graph");
    assertTrue(input.path("manualDiscovery").asBoolean());
    assertEquals(input, json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson()));

    var board = json.treeToValue(input, GraphTrace.Board.class);
    int size = level == 1 ? 5 : 7;
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    events.add(action(2, "visit", 0, null, "accepted"));
    events.add(action(3, "backtrack", 0, null, "rejected"));
    var path = new ArrayDeque<Integer>();
    var seen = new HashSet<Integer>();
    path.add(0);
    seen.add(0);
    int backtracks = 0;
    while (seen.size() < size) {
      int vertex = path.getLast();
      var next = board.edges().stream().filter(edge -> edge.from() == vertex || edge.to() == vertex)
          .map(edge -> edge.from() == vertex ? edge.to() : edge.from()).filter(neighbor -> !seen.contains(neighbor))
          .max(Comparator.naturalOrder());
      if (next.isPresent()) {
        events.add(action(events.size() + 1, "visit", next.get(), null, "accepted"));
        path.addLast(next.get());
        seen.add(next.get());
      } else {
        events.add(action(events.size() + 1, "backtrack", path.removeLast(), null, "accepted"));
        backtracks++;
      }
    }
    assertTrue(backtracks > 0);
    events.add(timedLifecycle(events.size() + 1, "completed", 0));
    var body = payload("dfs", input, events);
    body.put("difficulty", difficulty);
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isOk());

    var rows = read(token, id, "").path("events");
    for (int index = 1; index < rows.size() - 1; index++) {
      var row = rows.get(index);
      var evaluation = row.path("evaluation");
      assertEquals(events.get(index).get("action"), row.path("event").path("action").asText());
      assertTrue(evaluation.path("inputVerified").asBoolean());
      assertTrue(evaluation.path("clientOutcomeMatches").asBoolean());
      assertEquals(index != 2, evaluation.path("correct").asBoolean());
    }
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEarned(id, level + 1, 950);
  }

  @ParameterizedTest
  @CsvSource({"0,easy,2", "1,medium,2", "2,hard,2", "2,hard,1"})
  void assignedDfsStackUsesIssuedDifficultyTimeAndVerifiedScore(int level, String difficulty, int version) throws Exception {
    String email = "stack.dfs." + difficulty + "." + version + "@example.test";
    String token = register(email);
    String learner = accounts.byEmail(email).id();
    String teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
    String classroom = classrooms.save(teacher, null,
        new SaveClassroomRequest("DFS Stack", "", ClassroomLevel.BASIC)).getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom, learner);
    String assignment = assignments.save(teacher, null, new SaveAssignmentRequest(classroom, "DFS Stack", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("dfs"),
        Map.of("dfs", new AssignmentLessonConfigRequest(80, GameDifficulty.fromValue(difficulty), null)))).getId();
    var request = post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "dfs").param("client", "unity").param("randomInput", "true").param("dfsStack", "true")
        .param("level", Integer.toString(level)).param("assignmentId", assignment);
    boolean unique = version == GraphTrace.DFS_UNIQUE_STACK_VERSION;
    if (unique) request.param("dfsStackVersion", Integer.toString(version));
    var issued = json.readTree(mvc.perform(request).andExpect(status().isCreated())
        .andExpect(jsonPath("$.timeLimitSeconds").value(80)).andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = issued.path("graph");
    assertEquals(version, input.path("dfsStackVersion").asInt());
    assertEquals(level > 0, input.path("manualDiscovery").asBoolean());
    var saved = challenges.findById(id.toString()).orElseThrow();
    assertEquals(assignment, saved.getAssignmentId());
    assertEquals(difficulty, saved.getDifficulty());
    assertEquals(input, json.readTree(saved.getInputJson()));
    fixtures.update("UPDATE game_challenges SET issued_at=issued_at-interval '10 seconds' WHERE id=?", id.toString());

    var board = json.treeToValue(input, GraphTrace.Board.class);
    var actions = new ArrayList<Map<String, Object>>();
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    var wrong = action(2, "visit", unique ? board.edges().getFirst().to() : 0, null, "rejected");
    if (!unique) wrong.put("details", Map.of("gesture", "non_top_card"));
    events.add(wrong);
    var stack = new ArrayDeque<Integer>();
    var visited = new HashSet<Integer>();
    var discovered = new HashSet<Integer>();
    stack.push(0);
    discovered.add(0);
    while (!stack.isEmpty()) {
      int vertex = stack.pop();
      if (!visited.add(vertex)) continue;
      actions.add(Map.of("action", "visit", "index", vertex));
      var neighbors = board.edges().stream().filter(edge -> edge.from() == vertex || edge.to() == vertex)
          .map(edge -> edge.from() == vertex ? edge.to() : edge.from()).filter(next -> !visited.contains(next))
          .sorted(Comparator.reverseOrder()).toList();
      for (int neighbor : neighbors) {
        if (unique && !discovered.add(neighbor)) continue;
        stack.push(neighbor);
        if (level > 0) actions.add(Map.of("action", "push", "index", neighbor));
      }
    }
    for (var move : actions)
      events.add(action(events.size() + 1, (String) move.get("action"), (Integer) move.get("index"), null, "accepted"));
    assertEquals(level == 0 ? 4 : level == 1 ? 5 : 7, visited.size());
    if (unique && level > 0)
      assertEquals(visited.size() - 1, actions.stream().filter(move -> "push".equals(move.get("action"))).count());
    var completed = timedLifecycle(events.size() + 1, "completed", 10_000);
    completed.put("elapsedMs", 10_000);
    events.add(completed);
    var report = payload("dfs", input, events.subList(0, Math.min(4, events.size() - 1)));
    report.put("assignmentId", assignment);
    report.put("difficulty", difficulty);
    report.put("serverChallengeId", id);
    report.put("source", "classroom");
    upload(token, id, report).andExpect(status().isOk());
    report.put("events", events);
    upload(token, id, report).andExpect(status().isOk());
    var rows = read(token, id, "").path("events");
    assertTrue(rows.get(1).path("evaluation").path("clientOutcomeMatches").asBoolean());
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEarned(id, level + 1, 825);

    var claim = Map.of("clientAttemptId", id, "assignmentId", assignment, "lessonId", "dfs", "stage", 1, "actions", actions);
    for (int replay = 0; replay < 2; replay++) {
      mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
          .content(json.writeValueAsString(claim))).andExpect(status().isOk())
          .andExpect(jsonPath("$.attemptScore.timeScore").value(825)).andExpect(jsonPath("$.attemptScore.stars").value(3));
    }
    assertEquals(1, fixtures.scalar("SELECT count(*) FROM completion_records WHERE user_id=? AND assignment_id=? AND award_recorded",
        Integer.class, learner, assignment));
  }

  @Test void overBudgetRoadDraftKeepsActionsAndEarnsTimeScoreAfterRemovingExtraRoads() throws Exception {
    var token = register("roads.draft.score@example.test");
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
    var issued = json.readTree(mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "graph-basics").param("client", "web").param("level", "0")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    var id = UUID.fromString(issued.path("clientAttemptId").asText());
    int limit = issued.path("timeLimitSeconds").asInt();
    fixtures.update("UPDATE game_challenges SET issued_at=issued_at-(? * interval '1 second') WHERE id=?",
        limit / 2 + 1, id.toString());
    var input = json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    var builds = List.of(6, 7, 0, 2, 5, 9); // AE, BE, then the four roads in the final network
    for (int edge : builds) events.add(action(events.size() + 1, "build", edge, null, "accepted"));
    var removeBE = action(events.size() + 1, "build", 7, null, "undone");
    removeBE.put("details", Map.of("gesture", "remove"));
    events.add(removeBE); // Still above the budget.
    var body = payload("graph-basics", input, events);
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isOk());
    assertRankedScore(token, "all-time", 0);

    var removeAE = action(events.size() + 1, "build", 6, null, "undone");
    removeAE.put("details", Map.of("gesture", "remove"));
    events.add(removeAE);
    int activeMs = limit * 250;
    int expectedScore = LessonTiming.score(activeMs, limit, 0);
    var finish = timedLifecycle(events.size() + 1, "completed", activeMs);
    finish.put("elapsedMs", activeMs);
    finish.put("clientTimeScore", expectedScore);
    events.add(finish);
    upload(token, id, body).andExpect(status().isOk());
    upload(token, id, body).andExpect(status().isOk());

    var saved = read(token, id, "").path("events");
    assertEquals(events.size(), saved.size());
    for (int index = 0; index < builds.size(); index++) {
      var row = saved.get(index + 1);
      assertEquals(builds.get(index).intValue(), row.path("event").path("index").asInt());
      assertEquals("accepted", row.path("event").path("clientOutcome").asText());
      assertTrue(row.path("evaluation").path("correct").asBoolean());
      assertTrue(row.path("evaluation").path("clientOutcomeMatches").asBoolean());
    }
    for (int index = 1 + builds.size(); index < saved.size() - 1; index++) {
      var row = saved.get(index);
      assertEquals(events.get(index).get("index"), row.path("event").path("index").asInt());
      assertEquals("undone", row.path("event").path("clientOutcome").asText());
      assertEquals("remove", row.path("event").path("details").path("gesture").asText());
      assertTrue(row.path("evaluation").path("stateChanged").asBoolean());
    }
    assertTrue(saved.get(saved.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEquals(expectedScore, fixtures.scalar("SELECT time_score FROM game_stage_scores WHERE client_attempt_id=?",
        Integer.class, id.toString()));
    assertEquals(2, fixtures.scalar("SELECT stars FROM game_stage_scores WHERE client_attempt_id=?",
        Integer.class, id.toString()));
    assertEquals(0, fixtures.scalar("SELECT verified_errors FROM game_stage_scores WHERE client_attempt_id=?",
        Integer.class, id.toString()));
    assertRankedScore(token, "all-time", expectedScore);
  }

  @Test void sortAndSearchIssueAndStoreBoardsForEveryDifficulty() throws Exception {
    String token = register("issued.sort.search@example.test");
    var counts = Map.of("selection", List.of(5, 7, 8), "insertion", List.of(5, 6, 8),
        "merge", List.of(7, 8, 10), "quick", List.of(5, 7, 8), "linear", List.of(5, 8, 10), "binary", List.of(7, 9, 11));
    var difficulties = List.of("easy", "medium", "hard");
    for (var lesson : counts.keySet()) {
      boolean search = "linear".equals(lesson) || "binary".equals(lesson);
      var path = "/api/game/me/" + (search ? "search" : "sort") + "-challenges";
      for (int level = 0; level < difficulties.size(); level++) {
        String difficulty = difficulties.get(level);
        var request = post(path).header("Authorization", token).param("lessonId", lesson).param("difficulty", difficulty);
        var first = json.readTree(mvc.perform(request).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString());
        var board = first.path("input");
        assertEquals(difficulty, first.path("difficulty").asText());
        assertEquals(counts.get(lesson).get(level).intValue(), board.size(), lesson);
        assertTrue(first.path("timeLimitSeconds").asInt() > 0);
        var id = first.path("clientAttemptId").asText();
        var stored = challenges.findById(id).orElseThrow();
        var deck = json.readTree(stored.getInputJson());
        assertEquals(difficulty, stored.getDifficulty());
        assertEquals(board, deck.path(search ? "values" : "input"));
        if (search) {
          assertEquals(first.path("target"), deck.path("target"));
          assertEquals(1, StreamSupport.stream(board.spliterator(), false)
              .filter(first.path("target")::equals).count());
        } else {
          assertTrue(List.of("ascending", "descending").contains(first.path("sortOrder").asText()));
          assertEquals(first.path("sortOrder"), deck.path("sortOrder"));
        }
      }
      mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson).param("difficulty", "unknown"))
          .andExpect(status().isBadRequest());
    }
  }

  @ParameterizedTest
  @CsvSource({"tree-dfs,false", "tree-bfs,false", "tree-bfs,true"})
  void unityTreeTraversalIssuesValuesForAllRoundsAndChecksReportedBoards(String lesson, boolean legacy) throws Exception {
    String token = register("issued." + lesson + (legacy ? ".legacy" : "") + "@example.test");
    var request = post("/api/game/me/tree-traversal-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("client", "unity").param("includeNodes", "true");
    var issued = json.readTree(mvc.perform(request).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    var id = UUID.fromString(issued.path("clientAttemptId").asText());
    var stored = challenges.findById(id.toString()).orElseThrow();
    var board = (ObjectNode) json.readTree(stored.getInputJson());
    assertFalse(issued.path("flexibleWithinLevel").asBoolean(true));
    assertFalse(board.path("flexibleWithinLevel").asBoolean(true));
    if (legacy) {
      id = UUID.randomUUID();
      board.put("flexibleWithinLevel", true);
      challenges.saveAndFlush(new GameChallenge(id.toString(), stored.getUserId(), lesson, null,
          "hard", json.writeValueAsString(board), stored.getTimeLimitSeconds()));
    }
    var rounds = issued.path("rounds");
    var sizes = board.path("sizes");
    assertEquals(3, rounds.size());
    assertEquals(rounds, board.path("rounds"));
    boolean bfs = "tree-bfs".equals(lesson);
    var visits = legacy ? List.of(List.of(0, 2, 1), List.of(0, 2, 1, 4, 3), List.of(0, 2, 1, 6, 5, 4, 3))
        : bfs ? List.of(List.of(0, 1, 2), List.of(0, 1, 2, 3, 4), List.of(0, 1, 2, 3, 4, 5, 6))
        : List.of(List.of(0, 1, 3, 4, 2, 5, 6), List.of(3, 1, 4, 0, 5, 2, 6), List.of(3, 4, 1, 5, 6, 2, 0));
    var events = new ArrayList<Map<String, Object>>();
    var rejected = new HashSet<Integer>();
    JsonNode initial = null;
    for (int round = 0; round < 3; round++) {
      var nodes = rounds.get(round).path("nodes");
      assertEquals(sizes.get(round).asInt(), nodes.size());
      var snapshot = json.valueToTree(Map.of("roundIndex", round, "nodes", nodes, "rounds", rounds,
          "sizes", sizes, "breadthFirst", bfs, "flexibleWithinLevel", legacy));
      if (round == 0) initial = snapshot;
      var stage = lifecycle(events.size() + 1, round == 0 ? "started" : "stage");
      stage.put("inputSnapshot", snapshot);
      events.add(stage);
      for (int slot : visits.get(round)) {
        if (bfs && !legacy && (slot == 1 || round == 2 && slot == 3)) {
          rejected.add(events.size());
          events.add(action(events.size() + 1, "visit", slot == 1 ? 2 : 5, round, "accepted"));
        }
        events.add(action(events.size() + 1, "visit", slot, round, "accepted"));
      }
    }
    events.add(lifecycle(events.size() + 1, "completed"));
    var body = payload(lesson, initial, events);
    body.put("difficulty", "hard");
    body.put("serverChallengeId", id);
    upload(token, id, body).andExpect(status().isOk());
    var rows = read(token, id, "").path("events");
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    if (bfs && !legacy) assertEquals(4, rejected.size());
    for (int index = 0; index < events.size(); index++) {
      if (!"action".equals(events.get(index).get("kind"))) continue;
      var evaluation = rows.get(index).path("evaluation");
      assertTrue(evaluation.path("serverVerified").asBoolean());
      assertTrue(evaluation.path("correct").isBoolean());
      assertEquals(!rejected.contains(index), evaluation.path("correct").asBoolean());
    }

    ObjectNode wrong = initial.deepCopy();
    ((ObjectNode) wrong.get("nodes")).put("0", 0);
    body.put("inputSnapshot", wrong);
    var otherLog = UUID.randomUUID();
    upload(token, otherLog, body).andExpect(status().isOk());
    var mismatch = read(token, otherLog, "").path("events");
    assertFalse(mismatch.get(mismatch.size() - 1).path("evaluation").path("completionVerified").asBoolean());
  }

  @ParameterizedTest(name = "{0}: persist raw logs and derived observations")
  @MethodSource("edu.algoventure.GameplayObservationCases#all")
  void all33LessonsRetainWrongRetryAndAbandonedEvents(GameplayObservationCases.Case c) throws Exception {
    String email = "generic." + c.lesson() + "@example.test", token = register(email);
    String uid = accounts.byEmail(email).id();
    UUID id = UUID.randomUUID();
    var started = lifecycle(1, "started"); started.put("inputSnapshot", c.input());
    var wrong = action(2, c.action(), -1, c.target(), "accepted");
    var retry = action(3, c.action(), 125, c.target(), "accepted");
    var right = action(4, c.action(), c.index(), c.target(), "rejected");
    var abandoned = lifecycle(5, "abandoned"); abandoned.put("reason", "leave");
    var payload = payload(c.lesson(), c.input(), List.of(started, wrong, retry, right));
    upload(token, id, payload).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(4));
    String prefix = json.writeValueAsString(payload);
    payload.put("events", List.of(started, wrong, retry, right, abandoned));
    upload(token, id, payload).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("abandoned"));
    upload(token, id, payload).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(5));
    upload(token, id, json.readTree(prefix)).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(5));
    var read = read(token, id, "");
    assertEquals(5, read.path("events").size());
    var rows = read.path("events");
    assertEquals(-1, rows.get(1).path("event").path("index").asInt());
    assertEquals("accepted", rows.get(1).path("event").path("clientOutcome").asText());
    assertFalse(rows.get(1).path("evaluation").path("correct").asBoolean());
    assertTrue(rows.get(1).path("evaluation").path("firstResponse").asBoolean());
    assertFalse(rows.get(2).path("evaluation").path("firstResponse").asBoolean());
    assertTrue(rows.get(3).path("evaluation").path("correct").asBoolean(), c.lesson());
    assertTrue(rows.get(3).path("evaluation").path("serverVerified").asBoolean());
    assertFalse(rows.get(3).path("evaluation").path("inputVerified").asBoolean());
    assertEquals("validated_client_snapshot", rows.get(3).path("evaluation").path("inputProvenance").asText());
    var observed = read(token, id, "/observations");
    assertEquals("not_requested", observed.path("modelStatus").asText());
    assertEquals(3, observed.path("decisions").asInt());
    assertEquals(1, observed.path("correctDecisions").asInt());
    assertEquals(2, observed.path("retryDecisions").asInt());
    assertEquals(1, observed.path("observations").size());
    assertEquals(0, observed.path("observations").get(0).path("response").asInt());
    assertTrue(observed.path("observations").get(0).path("questionId").asText().startsWith("game-state-v1:"));
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=?", Integer.class, uid));
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE receipt_recorded AND user_id=?", Integer.class, uid));
    wrong.put("index", 0);
    upload(token, id, payload).andExpect(status().isConflict());
  }

  @Test
  void allNonBubbleLessonsPersistTimeScoreAtEveryDifficulty() throws Exception {
    String email = "time.score.gameplay@example.test", token = register(email);
    String uid = accounts.byEmail(email).id();
    var lessons = GameplayObservationCases.all().map(GameplayObservationCases.Case::lesson).toList();
    var lessonIds = new ArrayList<>(lessons);
    lessonIds.addAll(List.of("stack-mixed", "queue-mixed"));
    assertEquals(35, lessonIds.size());

    for (String lesson : lessonIds) {
      var difficulties = List.of("easy", "medium", "hard");
      int[] scores = { 1000, 713, 0 };
      for (int level = 0; level < difficulties.size(); level++) {
        var completed = lifecycle(1, "completed");
        completed.put("clientTimeScore", scores[level]);
        var body = payload(lesson, null, List.of(completed));
        body.put("difficulty", difficulties.get(level));
        body.remove("inputSnapshot");
        UUID id = UUID.randomUUID();
        upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").value(scores[level]));
        var saved = read(token, id, "");
        assertEquals(scores[level], saved.path("clientTimeScore").intValue(), lesson);
        assertEquals(difficulties.get(level), saved.path("metadata").path("difficulty").asText(), lesson);
        assertEquals(scores[level], saved.path("events").get(0).path("event").path("clientTimeScore").intValue(), lesson);
      }
    }
    assertEquals(105, fixtures.scalar("SELECT count(*) FROM learning_attempts WHERE user_id=? AND client_time_score IS NOT NULL", Integer.class, uid));
  }

  @Test void challengeProvenanceRequiresMatchingOwnerAndMetadata() throws Exception {
    String email = "generic.issued@example.test", token = register(email), stranger = register("generic.other@example.test");
    String uid = accounts.byEmail(email).id();
    UUID issuedId = UUID.randomUUID();
    var input = json.readTree("{\"input\":[3,1,2]}");
    challenges.saveAndFlush(new GameChallenge(issuedId.toString(), uid, "selection", null, "hard", input.toString()));
    var body = payload("selection", input, List.of(action(1, "select", 1, null, "accepted"), lifecycle(2, "completed")));
    body.put("difficulty", "hard"); body.put("serverChallengeId", issuedId);
    UUID telemetry = UUID.randomUUID();
    upload(stranger, telemetry, body).andExpect(status().isNotFound());
    upload(token, telemetry, body).andExpect(status().isOk());
    var result = read(token, telemetry, "");
    assertEquals("server_challenge", result.path("events").get(0).path("evaluation").path("inputProvenance").asText());
    assertTrue(result.path("events").get(0).path("evaluation").path("inputVerified").asBoolean());
    assertFalse(result.path("events").get(1).path("evaluation").path("completionVerified").asBoolean());
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=?", Integer.class, uid));
    body.put("difficulty", "easy");
    upload(token, UUID.randomUUID(), body).andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3})
  void linkedSearchVariesTheBoardAndTargetPositionAndReplaysTheIssuedRoute(int stage) throws Exception {
    var token = register("linked.random." + stage + "@example.test");
    var first = linkedSearchChallenge(token, stage);
    var values = linkedSearchValues(first);
    var target = first.path("target").intValue();
    int endpoint = values.indexOf(target);
    assertEquals(stage + 4, values.size());
    assertEquals(values.size(), values.stream().distinct().count());
    assertTrue(endpoint >= 0);

    boolean differentValues = false, differentPosition = false;
    for (int i = 0; i < 24 && !(differentValues && differentPosition); i++) {
      var another = linkedSearchChallenge(token, stage);
      var otherValues = linkedSearchValues(another);
      int otherEndpoint = otherValues.indexOf(another.path("target").intValue());
      assertEquals(stage + 4, otherValues.size());
      assertTrue(otherEndpoint >= 0);
      differentValues |= !otherValues.equals(values);
      differentPosition |= otherEndpoint != endpoint;
    }
    assertTrue(differentValues && differentPosition);

    var input = json.valueToTree(Map.of("stage", stage, "values", values, "target", target));
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    for (int i = 0; i <= endpoint; i++) events.add(action(events.size() + 1, "visit", i, null, "accepted"));
    events.add(action(events.size() + 1, "claim", endpoint, null, "accepted"));
    var completed = lifecycle(events.size() + 1, "completed");
    completed.put("clientTimeScore", 500);
    var body = payload("linked-search", input, events);
    body.put("serverChallengeId", first.path("clientAttemptId").asText());
    body.put("stage", stage);
    body.put("difficulty", List.of("easy", "medium", "hard").get(stage - 1));
    UUID id = UUID.randomUUID();
    upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").doesNotExist());
    var prefix = json.readTree(json.writeValueAsString(body));
    events.add(completed);
    upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"))
        .andExpect(jsonPath("$.clientTimeScore").value(500));
    upload(token, id, prefix).andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").value(500));
    completed.put("clientTimeScore", 501);
    upload(token, id, body).andExpect(status().isConflict());
    var rows = read(token, id, "").path("events");
    var claim = rows.get(rows.size() - 2).path("evaluation");
    assertTrue(claim.path("correct").asBoolean());
    assertTrue(claim.path("serverVerified").asBoolean());
    assertTrue(claim.path("inputVerified").asBoolean());
    assertTrue(rows.get(rows.size() - 1).path("evaluation").path("completionVerified").asBoolean());
    assertEquals(500, rows.get(rows.size() - 1).path("event").path("clientTimeScore").asInt());
  }

  @Test void rejectsOutOfRangeScoreAndScoreBeforeCompletion() throws Exception {
    String token = register("invalid.time.score@example.test");
    var event = lifecycle(1, "started");
    event.put("clientTimeScore", 500);
    var body = payload("queue-mixed", null, List.of(event));
    upload(token, UUID.randomUUID(), body).andExpect(status().isBadRequest());
    event.put("kind", "completed");
    for (int invalid : new int[] { -1, 1001 }) {
      event.put("clientTimeScore", invalid);
      upload(token, UUID.randomUUID(), body).andExpect(status().isBadRequest());
    }
  }

  private JsonNode linkedSearchChallenge(String token, int stage) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/linked-route-challenges").header("Authorization", token)
        .param("lessonId", "linked-search").param("stage", Integer.toString(stage)).param("randomInput", "true"))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
  }

  private List<Integer> linkedSearchValues(JsonNode challenge) {
    var values = new ArrayList<Integer>();
    challenge.path("input").forEach(value -> values.add(value.intValue()));
    return values;
  }

  @Test void lifecycleSnapshotsLongPauseAndChangedPrefixAreHandledWithoutLosingRawActions() throws Exception {
    String token = register("generic.lifecycle@example.test");
    UUID id = UUID.randomUUID();
    var input = json.readTree("{\"rows\":2,\"columns\":3,\"phase\":\"locate\",\"targets\":[2,4,0]}");
    var stage = lifecycle(5, "stage"); stage.put("inputSnapshot", Map.of("rows", 2, "columns", 3, "phase", "place", "holes", List.of(1, 3, 5)));
    var events = new ArrayList<Map<String, Object>>();
    events.add(action(1, "select", 2, null, "accepted"));
    events.add(lifecycle(2, "pause"));
    events.add(action(3, "select", 4, null, "accepted"));
    events.add(lifecycle(4, "resume"));
    events.add(stage);
    events.add(action(6, "place", 0, 1, "accepted"));
    events.add(lifecycle(7, "abandoned"));
    for (int i = 0; i < events.size(); i++) events.get(i).put("elapsedMs", 3_600_000 + 100 * i);
    var body = payload("matrix", input, events);
    upload(token, id, body).andExpect(status().isOk());
    var rows = read(token, id, "").path("events");
    assertEquals("action_while_paused", rows.get(2).path("evaluation").path("reason").asText());
    assertTrue(rows.get(5).path("evaluation").path("correct").asBoolean());
    assertNotEquals(rows.get(0).path("evaluation").path("questionId"), rows.get(5).path("evaluation").path("questionId"));
    stage.put("inputSnapshot", Map.of("rows", 2, "columns", 3, "phase", "place", "holes", List.of(0, 2, 4)));
    upload(token, id, body).andExpect(status().isConflict());
    body.put("events", List.of(lifecycle(2, "abandoned")));
    upload(token, UUID.randomUUID(), body).andExpect(status().isBadRequest());
  }



  @ParameterizedTest
  @CsvSource({"tree-dfs,0", "tree-bfs,0", "tree-dfs,45", "tree-bfs,15"})
  void randomizedTraversalUsesTheIssuedRuleAndScoresEachStageAgainstItsClock(String lesson, int middleLimit) throws Exception {
    String token = register("randomized." + lesson + "@example.test");
    boolean bfs = lesson.equals("tree-bfs");
    fixtures.update("UPDATE algorithms SET config=? WHERE id=?", "{\"timeLimit\":60}", lesson);
    if (middleLimit > 0) {
      fixtures.update("UPDATE algorithms SET config=? WHERE id=?", json.writeValueAsString(
          Map.of("timeLimit", 60, "timeLimitsByDifficulty", Map.of("medium", middleLimit))), lesson);
      mvc.perform(post("/api/game/me/tree-traversal-challenges").header("Authorization", token)
          .param("lessonId", lesson).param("client", "unity").param("includeNodes", "true"))
          .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(60))
          .andExpect(jsonPath("$.stageTimeLimits").doesNotExist());
    }
    var response = mvc.perform(post("/api/game/me/tree-traversal-challenges")
        .header("Authorization", token).param("lessonId", lesson).param("client", "unity")
        .param("includeNodes", "true").param("randomRules", "true").param("stageTimers", "true"))
        .andExpect(status().isCreated()).andReturn().getResponse();
    var issued = json.readTree(response.getContentAsString());
    assertEquals(60, issued.path("timeLimitSeconds").asInt());
    UUID id = UUID.fromString(issued.path("clientAttemptId").asText());
    var board = (ObjectNode) json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    var rounds = issued.path("rounds");
    assertEquals(rounds, board.path("rounds"));
    assertFalse(issued.path("flexibleWithinLevel").asBoolean(true));
    if (middleLimit > 0) {
      assertEquals(json.valueToTree(List.of(60, middleLimit, 60)), issued.path("stageTimeLimits"));
      assertEquals(issued.path("stageTimeLimits"), board.path("stageTimeLimits"));
      fixtures.update("UPDATE algorithms SET config=? WHERE id=?", "{\"timeLimit\":300}", lesson);
      fixtures.update("UPDATE game_challenges SET issued_at=CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", id.toString());
    }

    int roundMs = middleLimit > 0 ? 16_000 : 0;
    var events = new ArrayList<Map<String, Object>>();
    var proof = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    for (int round = 0; round < 3; round++) {
      var plan = rounds.get(round);
      String rule = plan.path("order").asText();
      assertTrue((bfs ? List.of("left-first", "right-first") : List.of("preorder", "inorder", "postorder")).contains(rule));
      var nodes = plan.path("nodes");
      int size = nodes.size();
      assertTrue(size >= 5 + round * 3 && size <= 7 + round * 3);
      var visited = new ArrayList<Integer>();
      traversedSlots(nodes, 0, bfs ? "preorder" : rule, visited);
      assertEquals(size, visited.size());
      if (bfs) {
        // Numeric slot ordering within a level follows the issued left/right rule.
        visited.sort(java.util.Comparator.<Integer>comparingInt(slot -> 31 - Integer.numberOfLeadingZeros(slot + 1))
            .thenComparingInt(slot -> "right-first".equals(rule) ? -slot : slot));
      }
      assertEquals(size, board.path("sizes").get(round).asInt());
      if (round > 0) {
        var advance = timedLifecycle(events.size() + 1, "stage", round * roundMs);
        advance.put("inputSnapshot", board.deepCopy().put("roundIndex", round));
        events.add(advance);
      }
      // A wrong node must stay in the raw log and not advance the verified prefix.
      events.add(action(events.size() + 1, "visit", visited.get(1), round, "rejected"));
      for (int slot : visited) {
        events.add(action(events.size() + 1, "visit", slot, round, "accepted"));
        proof.add(Map.of("action", "visit", "index", slot, "target", round));
      }
      var finish = timedLifecycle(events.size() + 1, round == 2 ? "completed" : "stage_completed", (round + 1) * roundMs);
      finish.put("clientTimeScore", 950);
      events.add(finish);
    }
    int elapsed = 0;
    for (var event : events) {
      int active = event.get("details") instanceof Map<?, ?> details ? (int) details.get("activePlayMs") : 0;
      elapsed = Math.max(elapsed, Math.max((int) event.get("elapsedMs"), active));
      event.put("elapsedMs", elapsed);
    }
    var log = payload(lesson, board, events);
    log.put("difficulty", "hard");
    log.put("serverChallengeId", id);
    log.put("timingRulesVersion", 1);
    String completion = json.writeValueAsString(Map.of("clientAttemptId", id, "lessonId", lesson,
        "stage", 1, "actions", proof));
    if (middleLimit == 0) {
      fixtures.update("UPDATE game_challenges SET issued_at=CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", id.toString());
    }
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(completion))
        .andExpect(middleLimit == 0 ? status().isBadRequest() : status().isServiceUnavailable())
        .andExpect(jsonPath("$.message").value(middleLimit == 0 ? "Lượt chơi đã hết thời gian."
            : "Nhật ký các chặng đang chờ đồng bộ. Vui lòng thử lại."));
    upload(token, id, log).andExpect(status().isOk());
    var terminal = read(token, id, "").path("events").get(events.size() - 1).path("evaluation").path("attemptOutcome");
    assertEquals(middleLimit != 15, terminal.path("verified").asBoolean());
    if (middleLimit == 15) {
      assertEarned(id, 1, 683);
      assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM game_stage_scores WHERE client_attempt_id=?",
          Integer.class, id.toString()));
      mvc.perform(post("/api/game/me/completions").header("Authorization", token)
          .contentType("application/json").content(completion))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("Máy chủ chưa xác minh hoàn thành đủ ba chặng trong thời gian đã cấp."));
    } else {
      for (int stage = 1; stage <= 3; stage++) {
        int points = middleLimit == 0 ? 950 : stage == 2 ? 600 : 683;
        assertEarned(id, stage, points);
      }
      String user = challenges.findById(id.toString()).orElseThrow().getUserId();
      for (String prerequisite : LessonPrerequisites.requiredBefore(lesson)) {
        fixtures.update("""
            INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
            VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)
            """, UUID.randomUUID().toString(), user, prerequisite);
      }
      mvc.perform(post("/api/game/me/completions").header("Authorization", token)
          .contentType("application/json").content(completion))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.attemptScore.timeScore").value(middleLimit == 0 ? 950 : 683))
          .andExpect(jsonPath("$.attemptScore.stars").value(middleLimit == 0 ? 3 : 2))
          .andExpect(jsonPath("$.completed." + lesson).value(true));
    }
    var all = read(token, id, "").path("events");
    var decisions = StreamSupport.stream(all.spliterator(), false)
        .filter(item -> "action".equals(item.path("event").path("kind").asText())).toList();
    assertEquals(board.path("sizes").get(0).asInt() + board.path("sizes").get(1).asInt()
        + board.path("sizes").get(2).asInt() + 3, decisions.size());
    for (var item : decisions) {
      var evaluation = item.path("evaluation");
      var context = evaluation.path("treeTraversal");
      int stage = context.path("stage").asInt();
      assertTrue(stage >= 1 && stage <= 3);
      assertEquals(rounds.get(stage - 1).path("order"), context.path("order"));
      assertEquals(board.path("sizes").get(stage - 1), context.path("nodeCount"));
      assertTrue(evaluation.path("clientOutcomeMatches").asBoolean());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"tree-dfs", "tree-bfs"})
  void manualTreeGesturesCountTowardTheOfficialScore(String lesson) throws Exception {
    boolean dfs = "tree-dfs".equals(lesson);
    var token = register("manual." + lesson + "@example.test");
    fixtures.update("UPDATE algorithms SET config=? WHERE id=?", "{\"timeLimit\":300}", lesson);
    String issuedId = json.readTree(mvc.perform(post("/api/game/me/tree-traversal-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("client", "unity").param("includeNodes", "true")
        .param("treeActionVersion", "1"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.treeActionVersion").value(1))
        .andReturn().getResponse().getContentAsString()).path("clientAttemptId").asText();
    UUID id = UUID.fromString(issuedId);
    fixtures.update("UPDATE game_challenges SET issued_at=CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", issuedId);
    var challenge = challenges.findById(issuedId).orElseThrow();
    var issued = (ObjectNode) json.readTree(challenge.getInputJson());
    var board = json.treeToValue(issued, TreeTraversalTrace.Board.class);
    var snapshot = issued.deepCopy();
    snapshot.remove("treeActionVersion"); // Capability comes from the issued challenge, never the report.
    var events = new ArrayList<Map<String, Object>>();
    var proof = new ArrayList<Map<String, Object>>();
    var rejectedSequences = new ArrayList<Integer>();
    events.add(lifecycle(1, "started"));
    var body = payload(lesson, snapshot, events);
    body.put("serverChallengeId", id);
    body.put("difficulty", "hard");
    int points = dfs ? 53 : 850;
    for (int round = 0; round < 3; round++) {
      if (round > 0) {
        var advance = timedLifecycle(events.size() + 1, "stage", 0);
        advance.put("inputSnapshot", snapshot.deepCopy().put("roundIndex", round));
        events.add(advance);
      }
      var wrong = round == 2 ? new LinkedHashMap<>(dfs ? Map.of("expand", 1, "push", 2, "visit", 1)
          : Map.of("enqueue", 1, "visit", 1)) : new LinkedHashMap<String, Integer>();
      if (round == 1) wrong.put(dfs ? "push" : "enqueue", 1);
      for (var move : TreeTraversalTrace.roundActions(board, round)) {
        Integer count = wrong.remove(move.action());
        for (int i = 0; count != null && i < count; i++) {
          int wrongSlot = move.index() == 0 ? 1 : 0;
          rejectedSequences.add(events.size() + 1);
          events.add(action(events.size() + 1, move.action(), wrongSlot, round, "rejected"));
        }
        events.add(action(events.size() + 1, move.action(), move.index(), round, "accepted"));
        if ("visit".equals(move.action())) proof.add(Map.of("action", "visit", "index", move.index(), "target", round));
      }
      assertTrue(wrong.isEmpty());
      int active = round == 2 && dfs ? 59_250 : 0;
      var finish = timedLifecycle(events.size() + 1, round == 2 ? "completed" : "stage_completed", active);
      finish.put("elapsedMs", Math.max(active, (int) finish.get("elapsedMs")));
      finish.put("clientTimeScore", round == 0 ? 1000 : round == 1 ? 950 : points);
      events.add(finish);
      if (round == 1) upload(token, id, body).andExpect(status().isOk());
    }
    for (String prerequisite : LessonPrerequisites.requiredBefore(lesson)) {
      fixtures.update("""
          INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
          VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)
          """, UUID.randomUUID().toString(), challenge.getUserId(), prerequisite);
    }
    String completion = json.writeValueAsString(Map.of("clientAttemptId", id, "lessonId", lesson,
        "stage", 1, "actions", proof));
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(completion)).andExpect(status().isServiceUnavailable());
    upload(token, id, body).andExpect(status().isOk());
    upload(token, id, body).andExpect(status().isOk());
    assertEarned(id, 1, 1000);
    assertEarned(id, 2, 950);
    assertEarned(id, 3, points);
    var saved = read(token, id, "").path("events");
    for (int sequence : rejectedSequences) {
      var grade = saved.get(sequence - 1).path("evaluation");
      assertTrue(grade.path("serverVerified").asBoolean());
      assertTrue(grade.path("clientOutcomeMatches").asBoolean());
      assertFalse(grade.path("correct").asBoolean(true));
    }
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(completion)).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.timeScore").value(points))
        .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(dfs ? 4 : 2))
        .andExpect(jsonPath("$.attemptScore.stars").value(dfs ? 1 : 3));
  }

  @Test void duplicateRoadsDoNotReduceTheOfficialGraphBasicsScore() throws Exception {
    var token = register("roads.duplicate.score@example.test");
    var issued = json.readTree(mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", "graph-basics").param("client", "unity").param("level", "2"))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(issued.path("clientAttemptId").asText());
    var board = (ObjectNode) json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    assertEquals(1, board.remove("roadActionVersion").asInt());
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    events.add(action(2, "build", 0, null, "accepted")); // AB
    for (int i = 0; i < 4; i++) events.add(action(events.size() + 1, "build", 0, null, "rejected"));
    var remove = action(events.size() + 1, "build", 0, null, "undone");
    remove.put("details", Map.of("gesture", "remove"));
    events.add(remove);
    var roads = List.of(0, 1, 8, 9, 19, 20);
    for (int road : roads) events.add(action(events.size() + 1, "build", road, null, "accepted"));
    var finish = timedLifecycle(events.size() + 1, "completed", 0);
    finish.put("clientTimeScore", 1000);
    events.add(finish);
    var body = payload("graph-basics", board, events);
    body.put("serverChallengeId", id);
    body.put("difficulty", "hard");
    upload(token, id, body).andExpect(status().isOk());
    var completion = json.writeValueAsString(Map.of("clientAttemptId", id, "lessonId", "graph-basics", "stage", 1,
        "actions", roads.stream().map(road -> Map.of("action", "build", "index", road)).toList()));
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(completion)).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.timeScore").value(1000))
        .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(0))
        .andExpect(jsonPath("$.attemptScore.stars").value(3));
  }

  private void traversedSlots(JsonNode nodes, int slot, String order, List<Integer> result) {
    if (!nodes.has(Integer.toString(slot))) return;
    if ("preorder".equals(order)) result.add(slot);
    traversedSlots(nodes, 2 * slot + 1, order, result);
    if ("inorder".equals(order)) result.add(slot);
    traversedSlots(nodes, 2 * slot + 2, order, result);
    if ("postorder".equals(order)) result.add(slot);
  }

  @Test void leaderboardSumsOnlyTheBestVerifiedClockScorePerDifficulty() throws Exception {
    var token = register("ranked.stage.clocks@example.test");
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
    var first = completeLinearForRanking(token, "easy", 1);
    var improved = completeLinearForRanking(token, "easy", 0);
    var slowerReplay = completeLinearForRanking(token, "easy", 2);
    var medium = completeLinearForRanking(token, "medium", 1);
    var hard = completeLinearForRanking(token, "hard", 0);

    assertEarned(first, 1, 950);
    assertEarned(improved, 1, 1000);
    assertEarned(slowerReplay, 1, 850);
    assertEarned(medium, 2, 950);
    assertEarned(hard, 3, 1000);
    assertRankedScore(token, "weekly", 2950);
    assertRankedScore(token, "all-time", 2950);

    fixtures.update("UPDATE game_stage_scores SET earned_at=earned_at-INTERVAL '14 days' WHERE client_attempt_id=?", improved.toString());
    assertRankedScore(token, "weekly", 2900);
    assertRankedScore(token, "all-time", 2950);
  }

  @Test void aVerifiedTreeStageCountsBeforeFinishingTheCourseAndSurvivesExit() throws Exception {
    var token = register("ranked.tree.stages@example.test");
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
    var issued = json.readTree(mvc.perform(post("/api/game/me/tree-traversal-challenges")
        .header("Authorization", token).param("lessonId", "tree-bfs").param("client", "unity")
        .param("includeNodes", "true")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(issued.path("clientAttemptId").asText());
    var snapshot = json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    // Claiming a completed stage before traversing any nodes earns no points.
    events.add(timedLifecycle(2, "stage_completed", 0));
    var log = payload("tree-bfs", snapshot, events);
    log.put("difficulty", "hard");
    log.put("serverChallengeId", id);
    upload(token, id, log).andExpect(status().isOk());
    assertRankedScore(token, "all-time", 0);

    for (int slot = 0; slot < 3; slot++) events.add(action(events.size() + 1, "visit", slot, 0, "accepted"));
    events.add(timedLifecycle(events.size() + 1, "stage_completed", 0));
    upload(token, id, log).andExpect(status().isOk());
    upload(token, id, log).andExpect(status().isOk());
    assertEarned(id, 1, 1000);
    assertRankedScore(token, "all-time", 1000);

    var abandoned = lifecycle(events.size() + 1, "abandoned");
    abandoned.put("reason", "leave");
    events.add(abandoned);
    upload(token, id, log).andExpect(status().isOk());
    assertRankedScore(token, "all-time", 1000);
    assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM game_stage_scores WHERE client_attempt_id=?",
        Integer.class, id.toString()));
  }

  private UUID completeLinearForRanking(String token, String difficulty, int mistakes) throws Exception {
    var issued = json.readTree(mvc.perform(post("/api/game/me/search-challenges").header("Authorization", token)
        .param("lessonId", "linear").param("difficulty", difficulty)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    UUID id = UUID.fromString(issued.path("clientAttemptId").asText());
    var snapshot = json.readTree(challenges.findById(id.toString()).orElseThrow().getInputJson());
    var events = new ArrayList<Map<String, Object>>();
    events.add(lifecycle(1, "started"));
    for (int attempt = 0; attempt < mistakes; attempt++) events.add(action(events.size() + 1, "scan", 1, null, "accepted"));
    var values = snapshot.path("values");
    for (int slot = 0; slot < values.size(); slot++) {
      events.add(action(events.size() + 1, "scan", slot, null, "accepted"));
      if (values.get(slot).equals(snapshot.path("target"))) {
        events.add(action(events.size() + 1, "claim", slot, null, "accepted"));
        break;
      }
    }
    var finish = timedLifecycle(events.size() + 1, "completed", 0);
    finish.put("clientTimeScore", 5);
    events.add(finish);
    var log = payload("linear", snapshot, events);
    log.put("difficulty", difficulty);
    log.put("serverChallengeId", id);
    upload(token, id, log).andExpect(status().isOk());
    return id;
  }

  private Map<String, Object> timedLifecycle(int sequence, String kind, int activeMs) {
    var event = lifecycle(sequence, kind);
    event.put("details", Map.of("activePlayMs", activeMs));
    return event;
  }

  private void assertEarned(UUID id, int stage, int expected) {
    assertEquals(expected, fixtures.scalar("SELECT time_score FROM game_stage_scores WHERE client_attempt_id=? AND stage=?",
        Integer.class, id.toString(), stage));
    assertEquals(LessonTiming.starsForScore(expected), fixtures.scalar("SELECT stars FROM game_stage_scores WHERE client_attempt_id=? AND stage=?",
        Integer.class, id.toString(), stage));
  }

  private void assertRankedScore(String token, String period, int expected) throws Exception {
    mvc.perform(get("/api/game/leaderboard").param("period", period).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(expected));
  }

  private String register(String email) throws Exception {
    var response = mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", email, "password", "Learner@12345", "fullName", "Telemetry Learner"))))
        .andExpect(status().isCreated()).andReturn().getResponse();
    return "Bearer " + json.readTree(response.getContentAsString()).path("token").asText();
  }
  private Map<String, Object> payload(String lesson, JsonNode input, List<Map<String, Object>> events) {
    var value = new LinkedHashMap<String, Object>(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", lesson,
        "mode", "play", "source", "map", "difficulty", "easy", "stage", 1, "startedAt", "2026-11-14T00:00:00Z", "events", events));
    value.put("inputSnapshot", input);
    return value;
  }
  private Map<String, Object> lifecycle(int sequence, String kind) {
    return new LinkedHashMap<>(Map.of("eventId", UUID.randomUUID(), "sequence", sequence, "kind", kind,
        "elapsedMs", sequence * 100, "occurredAt", "2026-11-14T00:00:01Z"));
  }
  private Map<String, Object> action(int sequence, String kind, int index, Integer target, String outcome) {
    var event = lifecycle(sequence, "action"); event.put("action", kind); event.put("index", index);
    if (target != null) event.put("target", target);
    event.put("clientOutcome", outcome); return event;
  }
  private ResultActions upload(String token, UUID id, Object body) throws Exception {
    return mvc.perform(put("/api/game/me/learning-attempts/" + id).param("format", "gameplay-v1").header("Authorization", token)
        .contentType("application/json").content(json.writeValueAsString(body)));
  }
  private JsonNode read(String token, UUID id, String suffix) throws Exception {
    return json.readTree(mvc.perform(get("/api/game/me/learning-attempts/" + id + suffix).header("Authorization", token))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }
}
