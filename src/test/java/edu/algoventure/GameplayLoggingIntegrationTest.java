package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.service.AccountService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

@Import(PersistenceFixture.class)
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class GameplayLoggingIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PersistenceFixture fixtures;
  @Autowired AccountService accounts;
  @Autowired GameChallengeRepository challenges;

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
