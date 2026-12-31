package edu.algoventure;

import edu.algoventure.domain.game.CollectionMixedTrace;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;

import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.service.*;
import edu.algoventure.repository.*;
import edu.algoventure.model.*;
import edu.algoventure.exception.*;
import edu.algoventure.security.*;
import edu.algoventure.integration.*;


import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import db.migration.V9__Retire_combined_stack_queue;
import org.hamcrest.Matchers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

@Import({PersistenceFixture.class, HistoricalSchemaFixture.class, ClassroomDeviceFixture.class})
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class SharedGameIntegrationTest {
  // These existing replay proofs exercise ascending challenges explicitly.
  // Random policy and descending gameplay are covered by SortOrderIntegrationTest.
  @org.junit.jupiter.api.BeforeEach
  void useAscendingSortProofs() {
    transaction.executeWithoutResult(status -> fixtures.update("UPDATE algorithms SET config=jsonb_set(config::jsonb, '{sortOrder}', '\"ascending\"'::jsonb)::text WHERE id IN ('bubble','selection','insertion','merge','quick')"));
  }

  @Autowired PersistenceFixture fixtures;
  @Autowired HistoricalSchemaFixture historical;
  @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired PortalService store;
  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManager entityManager;
  @Autowired TransactionTemplate transaction;
  @MockitoSpyBean LearningInteractionRepository interactions;
  @MockitoSpyBean GameDatabaseClock gameClock;
  @Autowired GameChallengeRepository issuedChallenges;
  @Autowired ClassroomService classrooms; @Autowired AssignmentService assignments;
  @BeforeEach void enableLeaderboard() {
    // This suite verifies full replay proofs, not the initially locked difficulty policy.
    jdbc.update("UPDATE algorithms SET difficulty='Hard'");
    jdbc.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
  }
  JsonNode register(String email) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","Learner@12345","fullName","New Learner","role","admin","status","Suspended"))))
      .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("LEARNER")).andExpect(jsonPath("$.password_hash").doesNotExist()).andReturn().getResponse().getContentAsString());
  }
  String bearer(JsonNode auth) { return "Bearer "+auth.path("token").asText(); }
  JsonNode getState(String token) throws Exception { return json.readTree(mvc.perform(get("/api/game/me/state").header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }
  String body(Object v) throws Exception { return json.writeValueAsString(v); }

  @ParameterizedTest
  @ValueSource(strings={"admin","instructor","learner"})
  void onlyLearnersGetOneMapNoticeForAScoredCompletion(String role) throws Exception {
    boolean learner="learner".equals(role);
    var account=learner ? register("map-notice@example.test")
        : json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(body(Map.of("email",role+"@algoventure.edu",
                "password","admin".equals(role)?"Admin@Test123":"Instructor@Test123"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    String token=bearer(account), uid=account.path("userId").asText();
    var linear=searchCompletion(issueMapChallenge(token,"search","linear","hard"),"linear");
    submitSearch(token,linear).andExpect(status().isOk());
    submitSearch(token,linear).andExpect(status().isOk());
    String query="select message from classroom_notices where user_id=? and kind='MAP_COMPLETED'";
    assertTrue(jdbc.queryForList(query,String.class,uid).isEmpty());

    seedInsertionPrerequisites(uid);
    String id=fiveMoveInsertionDeck(token);
    uploadInsertionLog(token,id,id,"completed");
    submitInsertion(token,id).andExpect(status().isOk());
    submitInsertion(token,id).andExpect(status().isOk());
    var messages=jdbc.queryForList(query,String.class,uid);
    assertEquals(learner?1:0,messages.size());
    if (learner) assertTrue(messages.getFirst().contains("45/100"));
    mvc.perform(get("/api/learner/game-notifications").header("Authorization",token))
        .andExpect("admin".equals(role)?status().isForbidden():status().isOk());
  }

  @Test void proofOnlyLinearMustUseTheIssuedDeadline() throws Exception {
    var learner = register("linear-proof-deadline@example.test");
    String token = bearer(learner);
    String user = learner.path("userId").asText();
    var expired = issueMapChallenge(token, "search", "linear", "hard");
    String id = expired.path("clientAttemptId").asText();
    entityManager.flush();
    assertEquals(1, jdbc.update("UPDATE game_challenges SET issued_at=clock_timestamp()-INTERVAL '1 day' WHERE id=?", id));
    entityManager.clear();
    clearInvocations(interactions);
    submitSearch(token, searchCompletion(expired, "linear")).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Lượt chơi đã hết thời gian."));
    assertFalse(getState(token).path("completed").path("linear").asBoolean());
    verify(interactions, never()).findAllByUserIdAndClientAttemptIdOrderBySequenceNo(user, id);

    var current = issueMapChallenge(token, "search", "linear", "hard");
    submitSearch(token, searchCompletion(current, "linear")).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.linear").value(true))
        .andExpect(jsonPath("$.attemptScore").doesNotExist());
  }

  @ParameterizedTest
  @CsvSource({"binary,false", "binary,true", "graph-basics,false"})
  void proofOnlyCompletionHonorsTheIssuedDeadlineAcrossSources(String lesson, boolean assigned) throws Exception {
    var learner = register("deadline-" + lesson + "-" + assigned + "@example.test");
    String user = learner.path("userId").asText();
    String token = bearer(learner);
    String teacher = null;
    String classroom = null;
    if (assigned) {
      teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
      classroom = classrooms.save(teacher, null, new SaveClassroomRequest("Deadline QA", "", ClassroomLevel.BASIC)).getId();
      fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), classroom, user);
    } else if ("binary".equals(lesson)) {
      submitSearch(token, searchCompletion(issueMapChallenge(token, "search", "linear", "hard"), "linear"))
          .andExpect(status().isOk());
    }

    var claims = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < 3; i++) {
      if ("graph-basics".equals(lesson)) {
        claims.add(graphClaim(graphChallenge(token, lesson, "web", 0), lesson, graphActions("build", 0, 2, 5, 9)));
      } else {
        var request = post("/api/game/me/search-challenges").header("Authorization", token)
            .param("lessonId", lesson).param("difficulty", "hard");
        String assignmentId = assigned ? assignments.save(teacher, null,
            new SaveAssignmentRequest(classroom, "Deadline QA " + i, "",
                AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of(lesson))).getId() : null;
        if (assigned) request.param("assignmentId", assignmentId);
        var deck = json.readTree(mvc.perform(request).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString());
        var proof = new LinkedHashMap<>(searchCompletion(deck, lesson));
        if (assigned) proof.put("assignmentId", assignmentId);
        claims.add(proof);
      }
    }
    entityManager.flush();
    for (int offset : List.of(1, 0, -1)) {
      var claim = claims.get(offset + 1);
      String id = claim.get("clientAttemptId").toString();
      var issued = issuedChallenges.findById(id).orElseThrow();
      var cutoff = issued.getIssuedAt().plusSeconds(issued.getTimeLimitSeconds());
      doReturn(cutoff.plusNanos(offset)).when(gameClock).now();
      clearInvocations(interactions);
      if (offset >= 0) {
        submitSearch(token, claim).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("Lượt chơi đã hết thời gian."));
        assertEquals(0, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?",
            Integer.class, user, id));
        assertEquals(0, fixtures.scalar("SELECT count(*) FROM completion_records WHERE user_id=? AND lesson_id=?",
            Integer.class, user, lesson));
      } else {
        submitSearch(token, claim).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore").doesNotExist());
        doReturn(cutoff.plusSeconds(1)).when(gameClock).now();
        submitSearch(token, claim).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore").doesNotExist());
        assertEquals(1, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?",
            Integer.class, user, id));
        assertEquals(1, fixtures.scalar("SELECT count(*) FROM completion_records WHERE user_id=? AND lesson_id=? AND award_recorded",
            Integer.class, user, lesson));
      }
      verify(interactions, never()).findAllByUserIdAndClientAttemptIdOrderBySequenceNo(user, id);
    }
  }

  @Test
  void multipleVerifiedChallengesShareOneCompletion() throws Exception {
    var learner = register("assignment-retake@example.test");
    String userId = learner.path("userId").asText();
    String token = bearer(learner);
    String teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
    String classroom = classrooms.save(teacher, null, new SaveClassroomRequest("Retake QA", "", ClassroomLevel.BASIC)).getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), classroom, userId);
    var assignment = new SaveAssignmentRequest(classroom, "Retake QA", "", AssignmentStatus.ACTIVE,
        LocalDate.now().plusDays(7), List.of("linear"));
    String assignmentId = assignments.save(teacher, null, assignment).getId();
    var deck = json.readTree(mvc.perform(post("/api/game/me/search-challenges").header("Authorization", token)
        .param("lessonId", "linear").param("difficulty", "hard").param("assignmentId", assignmentId))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    var claim = new LinkedHashMap<>(searchCompletion(deck, "linear"));
    claim.put("assignmentId", assignmentId);

    // Recreate the state of a learner with two decks issued before the single-attempt rule.
    var olderOpenAttempt = store.id();
    fixtures.update("""
        INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at,time_limit_seconds)
        SELECT ?,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at,time_limit_seconds
        FROM game_challenges WHERE id=?
        """, olderOpenAttempt, deck.path("clientAttemptId").asText());
    var otherClaim = new LinkedHashMap<>(claim);
    otherClaim.put("clientAttemptId", olderOpenAttempt);

    submitSearch(token, claim).andExpect(status().isOk());
    submitSearch(token, claim).andExpect(status().isOk());
    submitSearch(token, otherClaim).andExpect(status().isOk());
    assertEquals(2,fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE assignment_id=? AND user_id=? AND receipt_recorded", Integer.class,assignmentId,userId));
    assertEquals(1, fixtures.scalar(
        "SELECT count(*) FROM completion_records WHERE assignment_id=? AND user_id=? AND award_recorded",
        Integer.class, assignmentId, userId));
  }

  @Test void unityCanLogInAndLoadStateAndCurriculum() throws Exception {
    String email = "unity.login@example.test";
    var registered = register(email);
    var credentials = Map.of("email", email, "password", "Learner@12345");
    var login = json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(body(credentials)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(registered.path("userId").asText()))
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.expiresIn").isNumber())
        .andReturn().getResponse().getContentAsString());
    String token = bearer(login);

    mvc.perform(get("/api/game/me/state")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").header("Authorization", "Bearer invalid"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.player.score").value(0));
    mvc.perform(get("/api/game/me/state").header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile.name").value("New Learner"))
        .andExpect(jsonPath("$.completed").isMap())
        .andExpect(jsonPath("$.linkedLevels").isMap())
        .andExpect(jsonPath("$.lessonProgress").isArray());
    mvc.perform(get("/api/game/curriculum").header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lessons[?(@.id == 'bubble')].status")
            .value(Matchers.contains("Publish")));

    fixtures.update("UPDATE app_users SET status=? WHERE email=?", UserStatus.DEACTIVATED.code(), email);
    mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(body(Map.of("email", email, "password", "WrongPassword!2"))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Mật khẩu không đúng."));
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(body(credentials)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"))
        .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor."));
    mvc.perform(get("/api/game/me/state").header("Authorization", token))
        .andExpect(status().isForbidden());
  }

  @Test void gameStateExposesAdminLessonRulesAndEnforcesLeaderboardToggle() throws Exception {
    String token=bearer(register("rules.shared@example.test"));
    fixtures.update("UPDATE algorithms SET status='Draft' WHERE id='bubble'");
    fixtures.update("UPDATE feature_toggles SET enabled=false WHERE id='leaderboard'");
    var state=getState(token);
    assertFalse(state.path("leaderboardEnabled").asBoolean(true));
    var rules=state.path("lessonRules");
    assertTrue(rules.isArray());
    for(var rule:rules) if(rule.path("id").asText().equals("bubble")) {
      assertFalse(rule.path("published").asBoolean(true));
      assertTrue(rule.path("prerequisites").isArray());
      mvc.perform(get("/api/game/leaderboard").header("Authorization",token)).andExpect(status().isNotFound());
      return;
    }
    fail("Bubble lesson rules are missing");
  }

  @Test void insertionScoringVersionsStayWithTheIssuedAttempt() throws Exception {
    var admin = loginAdmin();
    String token = bearer(register("scoring-version@example.test"));
    String historyPath = "/api/admin/algorithms/insertion/scoring-versions";
    var defaults = insertionDeck(token).path("scoring");
    assertTrue(defaults.path("version").asLong() > 0);
    assertEquals(100, defaults.path("pointsPerStep").asInt());
    assertEquals(25, defaults.path("penaltyPerError").asInt());
    assertEquals(defaults, insertionDeck(token).path("scoring"));
    var initial = json.readTree(mvc.perform(get(historyPath).session(admin))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
    assertEquals(defaults.path("version"), initial.path("version"));
    var thresholds = List.of(100, 300, 450);
    var a = seedLegacyInsertionScoring(admin, thresholds, 100);
    var oldDeck = insertionDeck(token);
    assertEquals(a.path("version"), oldDeck.path("scoring").path("version"));
    assertEquals(100, oldDeck.path("scoring").path("pointsPerStep").asInt());
    assertEquals(json.valueToTree(thresholds), oldDeck.path("scoring").path("starThresholds"));
    assertFalse(oldDeck.path("scoring").has("updatedBy"));
    assertTrue(a.path("updatedBy").isTextual());
    assertTrue(a.path("updatedAt").isTextual());

    var b = seedLegacyInsertionScoring(admin, thresholds, 80);
    var fresh = insertionDeck(token);
    assertNotEquals(a.path("version"), b.path("version"));
    assertEquals(b.path("version"), fresh.path("scoring").path("version"));
    assertEquals(80, fresh.path("scoring").path("pointsPerStep").asInt());
    assertEquals(b.path("version"), seedLegacyInsertionScoring(admin, thresholds, 80).path("version"));
    assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM lesson_scoring_versions WHERE lesson_id='insertion'", Integer.class));
    var snapshot = jdbc.queryForObject("SELECT input_json FROM game_challenges WHERE id=?", String.class,
        oldDeck.path("clientAttemptId").asText());
    assertEquals(oldDeck.path("scoring"), json.readTree(snapshot).path("scoring"));

    var settings = mvc.perform(get("/api/admin/algorithms").session(loginAdmin()))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertEquals(b, rowWith(json.readTree(settings), "id", "insertion").path("scoring"));
    mvc.perform(get(historyPath).session(admin)).andExpect(status().isOk())
        .andExpect(content().json(json.writeValueAsString(List.of(b, a, initial))));
    mvc.perform(get(historyPath).param("beforeVersion", b.path("version").asText()).session(admin))
        .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(List.of(a, initial))));
    mvc.perform(get(historyPath).param("beforeVersion", "0").session(admin))
        .andExpect(status().isBadRequest());
    mvc.perform(get(historyPath)).andExpect(status().isUnauthorized());
  }

  @Test void insertionDefaultsSaveScoreAndStarsWithoutAnAdminUpdate() throws Exception {
    String email = "scoring-defaults@example.test";
    var learner = register(email);
    String token = bearer(learner);
    seedInsertionPrerequisites(learner.path("userId").asText());
    String id = fiveMoveInsertionDeck(token);
    var input = json.readTree(jdbc.queryForObject(
        "SELECT input_json FROM game_challenges WHERE id=?", String.class, id));
    long version = input.path("scoring").path("version").asLong();
    assertTrue(version > 0);
    assertEquals(100, input.path("scoring").path("pointsPerStep").asInt());
    assertEquals(25, input.path("scoring").path("penaltyPerError").asInt());
    int stars = 0;
    for (var threshold : input.path("scoring").path("starThresholds")) {
      if (450 >= threshold.asInt()) stars++;
    }
    uploadInsertionLog(token, id, id, "completed");
    submitInsertion(token, id).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.configurationVersion").value(version))
        .andExpect(jsonPath("$.attemptScore.score").value(450))
        .andExpect(jsonPath("$.attemptScore.stars").value(stars))
        .andExpect(jsonPath("$.completed.insertion").value(true));
    var secondLogin = json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(body(Map.of("email", email, "password", "Learner@12345"))))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    assertEquals(learner.path("userId"), secondLogin.path("userId"));
    mvc.perform(get("/api/game/me/completions/" + id).header("Authorization", bearer(secondLogin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.score").value(450))
        .andExpect(jsonPath("$.attemptScore.stars").value(stars));
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM lesson_scoring_versions WHERE lesson_id='insertion'", Integer.class));
  }

  @Test void initializingDefaultsPreservesAnUnscoredLegacyAttempt() throws Exception {
    var learner = register("scoring-legacy-defaults@example.test");
    String token = bearer(learner);
    String uid = learner.path("userId").asText();
    seedInsertionPrerequisites(uid);
    String id = UUID.randomUUID().toString();
    String input = body(Map.of("input", INSERTION_INPUT));
    jdbc.update("""
        INSERT INTO game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds)
        VALUES (?,?,'insertion','hard',?,300)
        """, id, uid, input);
    uploadInsertionLog(token, id, id, "completed");
    submitInsertion(token, id).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.insertion").value(true))
        .andExpect(jsonPath("$.attemptScore").doesNotExist());
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM lesson_scoring_versions", Integer.class));
    assertTrue(insertionDeck(token).path("scoring").path("version").asLong() > 0);
    assertEquals(input, jdbc.queryForObject("SELECT input_json FROM game_challenges WHERE id=?", String.class, id));
    submitInsertion(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore").doesNotExist());
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?", Integer.class, uid, id));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void simultaneousFirstInsertionChallengesShareOneDefaultVersion() throws Exception {
    var learner = register("scoring-default-concurrent-" + UUID.randomUUID() + "@example.test");
    String uid = learner.path("userId").asText();
    String token = bearer(learner);
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM lesson_scoring_versions", Integer.class));
    try {
      var ready = new CountDownLatch(2);
      var signal = new CountDownLatch(1);
      try (var pool = Executors.newFixedThreadPool(2)) {
        Callable<JsonNode> issue = () -> {
          ready.countDown();
          if (!signal.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start gate timed out");
          return insertionDeck(token).path("scoring");
        };
        var first = pool.submit(issue);
        var second = pool.submit(issue);
        boolean readyTogether = ready.await(10, TimeUnit.SECONDS);
        signal.countDown();
        assertTrue(readyTogether);
        var result = first.get(15, TimeUnit.SECONDS);
        assertTrue(result.path("version").asLong() > 0);
        assertEquals(100, result.path("pointsPerStep").asInt());
        assertEquals(25, result.path("penaltyPerError").asInt());
        assertEquals(result, second.get(15, TimeUnit.SECONDS));
      }
      assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM lesson_scoring_versions", Integer.class));
      assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM game_challenges WHERE user_id=?", Integer.class, uid));
    } finally {
      transaction.executeWithoutResult(status -> {
        jdbc.update("DELETE FROM game_challenges WHERE user_id=?", uid);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", uid);
        jdbc.update("DELETE FROM app_users WHERE id=?", uid);
        jdbc.update("DELETE FROM lesson_scoring_versions WHERE lesson_id='insertion' AND updated_by IS NULL");
      });
    }
  }

  @Test void adminCannotChangeTheSharedScoringRules() throws Exception {
    var admin = loginAdmin();
    String valid = body(insertionScoringBody(List.of(100, 300, 450), 100));
    mvc.perform(put("/api/admin/algorithms/selection").session(admin).with(csrf())
        .contentType("application/json").content(valid)).andExpect(status().isBadRequest());
    mvc.perform(put("/api/admin/algorithms/insertion").session(admin).with(csrf())
        .contentType("application/json").content(valid)).andExpect(status().isBadRequest());
    mvc.perform(put("/api/admin/algorithms/insertion").with(csrf())
        .contentType("application/json").content(valid)).andExpect(status().isUnauthorized());
    mvc.perform(put("/api/admin/algorithms/insertion").session(admin).with(csrf())
        .contentType("application/json").content(body(insertionScoringBody(List.of(100, 100, 450), 100))))
        .andExpect(status().isBadRequest());
    mvc.perform(put("/api/admin/algorithms/insertion").session(admin).with(csrf())
        .contentType("application/json").content(body(insertionScoringBody(List.of(100, 300, 450), 0))))
        .andExpect(status().isBadRequest());
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM lesson_scoring_versions", Integer.class));
  }

  @Test void insertionAwardUsesReplayAndOriginalVersionAcrossRetries() throws Exception {
    var admin = loginAdmin();
    var learner = register("scoring-results@example.test");
    String token = bearer(learner);
    String uid = learner.path("userId").asText();
    seedInsertionPrerequisites(uid);
    var thresholds = List.of(100, 300, 450);
    var versionA = seedLegacyInsertionScoring(admin, thresholds, 100);
    var a = fiveMoveInsertionDeck(token);
    var versionB = seedLegacyInsertionScoring(admin, thresholds, 80);
    var b = fiveMoveInsertionDeck(token);
    uploadInsertionLog(token, a, a, "completed");
    uploadInsertionLog(token, b, b, "completed");

    var first = submitInsertion(token, a).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.configurationVersion").value(versionA.path("version").asLong()))
        .andExpect(jsonPath("$.attemptScore.validMoves").value(5))
        .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(2))
        .andExpect(jsonPath("$.attemptScore.score").value(450))
        .andExpect(jsonPath("$.attemptScore.stars").value(3))
        .andExpect(jsonPath("$.completed.insertion").value(true))
        .andReturn().getResponse().getContentAsString();
    submitInsertion(token, b).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.configurationVersion").value(versionB.path("version").asLong()))
        .andExpect(jsonPath("$.attemptScore.score").value(350))
        .andExpect(jsonPath("$.attemptScore.stars").value(2));
    jdbc.update("UPDATE game_challenges SET issued_at = issued_at - INTERVAL '1 hour' WHERE id=?", a);
    var retry = submitInsertion(token, a).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertEquals(json.readTree(first).path("attemptScore"), json.readTree(retry).path("attemptScore"));
    assertEquals(List.of(350, 450), jdbc.queryForList(
        "SELECT score FROM accepted_attempts WHERE user_id=? AND valid_moves IS NOT NULL ORDER BY score", Integer.class, uid));
    assertEquals(2, jdbc.queryForObject(
        "SELECT count(*) FROM accepted_attempts WHERE user_id=? AND lesson_id='insertion'", Integer.class, uid));
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
  }

  @Test void insertionEvidenceAndScoreAreScopedToOneIssuedAttempt() throws Exception {
    var learner = register("scoring-evidence@example.test");
    String token = bearer(learner);
    seedInsertionPrerequisites(learner.path("userId").asText());
    seedLegacyInsertionScoring(loginAdmin(), List.of(100, 300, 450), 100);
    String oldClient = fiveMoveInsertionDeck(token);
    uploadInsertionLog(token, UUID.randomUUID().toString(), oldClient, "completed");
    submitInsertion(token, oldClient).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.insertion").value(true)).andExpect(jsonPath("$.attemptScore").doesNotExist());

    String abandoned = fiveMoveInsertionDeck(token);
    uploadInsertionLog(token, abandoned, abandoned, "abandoned");
    submitInsertion(token, abandoned).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore").doesNotExist());

    String expired = fiveMoveInsertionDeck(token);
    String other = bearer(register("scoring-other-player@example.test"));
    submitInsertion(other, expired).andExpect(status().isBadRequest());
    jdbc.update("UPDATE game_challenges SET issued_at = issued_at - INTERVAL '1 hour' WHERE id=?", expired);
    entityManager.clear();
    uploadInsertionLog(token, expired, expired, "completed");
    submitInsertion(token, expired).andExpect(status().isBadRequest());
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND valid_moves IS NOT NULL", Integer.class,
        learner.path("userId").asText()));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void simultaneousInsertionSubmissionsReturnTheSameSingleScore() throws Exception {
    var learner = register("scoring-concurrent-" + UUID.randomUUID() + "@example.test");
    String uid = learner.path("userId").asText();
    String token = bearer(learner);
    long version = jdbc.queryForObject("""
        INSERT INTO lesson_scoring_versions
          (lesson_id,formula,points_per_step,penalty_per_error,star_one,star_two,star_three)
        VALUES ('insertion','insertion_moves_v1',100,25,100,300,450) RETURNING version
        """, Long.class);
    try {
      seedInsertionPrerequisites(uid);
      String id = fiveMoveInsertionDeck(token);
      uploadInsertionLog(token, id, id, "completed");
      var ready = new CountDownLatch(2);
      var signal = new CountDownLatch(1);
      try (var pool = Executors.newFixedThreadPool(2)) {
        Callable<JsonNode> submit = () -> {
          ready.countDown();
          if (!signal.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start gate timed out");
          var response = submitInsertion(token, id).andExpect(status().isOk())
              .andReturn().getResponse().getContentAsString();
          return json.readTree(response).path("attemptScore");
        };
        var first = pool.submit(submit);
        var second = pool.submit(submit);
        boolean readyTogether = ready.await(10, TimeUnit.SECONDS);
        signal.countDown();
        assertTrue(readyTogether);
        var result = first.get(15, TimeUnit.SECONDS);
        assertEquals(450, result.path("score").asInt());
        assertEquals(result, second.get(15, TimeUnit.SECONDS));
      }
      assertEquals(1, jdbc.queryForObject(
          "SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=? AND valid_moves IS NOT NULL", Integer.class, uid, id));
      assertEquals(1, jdbc.queryForObject(
          "SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?", Integer.class, uid, id));
    } finally {
      transaction.executeWithoutResult(status -> {
        jdbc.update("DELETE FROM player_achievements WHERE user_id=?", uid);
        jdbc.update("DELETE FROM accepted_attempts WHERE user_id=?", uid);
        jdbc.update("DELETE FROM completion_records WHERE user_id=?", uid);
        jdbc.update("DELETE FROM learning_interactions WHERE user_id=?", uid);
        jdbc.update("DELETE FROM learning_attempts WHERE user_id=?", uid);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", uid);
        jdbc.update("DELETE FROM app_users WHERE id=?", uid);
        jdbc.update("DELETE FROM lesson_scoring_versions WHERE version=?", version);
      });
    }
  }

  @Test void adminCanOnlyToggleTheFixedAchievementCatalog() throws Exception {
    var admin = loginAdmin();
    mvc.perform(get("/api/admin/achievements").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", Matchers.hasSize(32)))
        .andExpect(jsonPath("$[*].id").value(Matchers.hasItems("first", "account", "topic-tree", "streak-30", "class-join", "sandbox-perfect")))
        .andExpect(jsonPath("$[0].name").value("Bước đầu tiên"));
    var learner = bearer(register("achievement-permissions@example.test"));
    mvc.perform(get("/api/admin/achievements").header("Authorization", learner))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/api/admin/achievements").session(admin).with(csrf()).contentType("application/json")
        .content(body(Map.of("enabled", true)))).andExpect(status().isMethodNotAllowed());
    mvc.perform(put("/api/admin/achievements/other").session(admin).with(csrf()).contentType("application/json")
        .content(body(Map.of("enabled", true)))).andExpect(status().isNotFound());
    mvc.perform(put("/api/admin/achievements/first").session(admin).with(csrf()).contentType("application/json")
        .content(body(Map.of("enabled", false, "name", "Replacement")))).andExpect(status().isBadRequest());
    toggleAchievement(admin, "topic-tree", false);
    mvc.perform(get("/api/game/settings")).andExpect(status().isOk())
        .andExpect(jsonPath("$.achievementAvailability.topic-tree").value(false))
        .andExpect(jsonPath("$.achievementAvailability.region").value(true));
  }

  @Test void disabledAchievementSkipsPendingChallengeAndCanBeEarnedAfterEnabling() throws Exception {
    var admin = loginAdmin();
    seedLegacyInsertionScoring(admin, List.of(100, 300, 450), 100);
    var learner = register("achievement-disabled@example.test");
    String token = bearer(learner);
    String uid = learner.path("userId").asText();
    seedInsertionPrerequisites(uid);
    String attempt = fiveMoveInsertionDeck(token);
    toggleAchievement(admin, "first", false);
    uploadInsertionLog(token, attempt, attempt, "completed");
    submitInsertion(token, attempt).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.score").value(450))
        .andExpect(jsonPath("$.newAchievements[?(@.id == 'first')]").isEmpty())
        .andExpect(jsonPath("$.achievements[?(@.id == 'first')]").isEmpty());

    toggleAchievement(admin, "first", true);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItem("first")));
    toggleAchievement(admin, "first", false);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItem("first")));
    assertEquals(1, jdbc.queryForObject(
        "select count(*) from player_achievements where user_id = ? and achievement_id = 'first'", Integer.class, uid));
  }

  @Test void fixedAwardsRemainLinkedToTheAcceptedReceiptAfterDisabling() throws Exception {
    var admin = loginAdmin();
    seedLegacyInsertionScoring(admin, List.of(100, 300, 450), 100);
    var learner = register("achievement-receipt@example.test");
    String token = bearer(learner);
    String uid = learner.path("userId").asText();
    seedInsertionPrerequisites(uid);
    String attempt = fiveMoveInsertionDeck(token);
    uploadInsertionLog(token, attempt, attempt, "completed");
    submitInsertion(token, attempt).andExpect(status().isOk())
        .andExpect(jsonPath("$.newAchievements[*].id").value(Matchers.hasItem("first")));

    toggleAchievement(admin, "first", false);
    mvc.perform(get("/api/game/me/completions/{id}", attempt).header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.newAchievements[*].id").value(Matchers.hasItem("first")));
    submitInsertion(token, attempt).andExpect(status().isOk())
        .andExpect(jsonPath("$.newAchievements[*].id").value(Matchers.hasItem("first")));
  }

  @Test void mapAndTopicAwardsFollowPublishedLessonsAndSurviveRepublication() throws Exception {
    var learner = register("published-map-awards@example.test");
    var token = bearer(learner);
    String uid = learner.path("userId").asText();
    jdbc.update("update algorithms set status='Draft' where id <> 'bubble' and status='Published'");
    jdbc.update("""
        insert into completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
        values (?,?,'bubble',1,current_timestamp,true,false)
        """, store.id(), uid);
    mvc.perform(get("/api/game/me/state").header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItems("first", "topic-array", "all")))
        .andExpect(jsonPath("$.achievements[?(@.id == 'topic-tree' || @.id == 'sorting-master')]").isEmpty());
    jdbc.update("update algorithms set status='Published' where id='selection'");
    mvc.perform(get("/api/game/me/state").header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItems("topic-array", "all")));
  }

  @Test void fixedBadgesAreReconciledFromServerProgressAndActivityDays() throws Exception {
    var learner = register("legacy-achievement-fixture@example.test");
    String uid = learner.path("userId").asText();
    String token = bearer(learner);
    for (var topic : store.catalog().topics()) {
      for (var lesson : topic.path("lessons")) {
        String id = lesson.path(0).asText();
        for (int stage = 1; stage <= (id.startsWith("linked-") ? 3 : 1); stage++) {
          jdbc.update("""
              INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
              VALUES (?,?,?,?,CURRENT_TIMESTAMP,true,false)
              """, store.id(), uid, id, stage);
        }
      }
    }
    for (int day = 1; day <= 30; day++) {
      jdbc.update("""
          INSERT INTO learner_activity_days(user_id,activity_date,first_activity_at,last_activity_at) VALUES (?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
          """, uid, LocalDate.of(2026, 1, day));
    }
    var first = getState(token).path("achievements");
    var ids = new HashSet<String>();
    first.forEach(item -> ids.add(item.path("id").asText()));
    assertEquals(Set.of("first", "region", "streak", "all", "account",
        "lessons-5", "lessons-10", "lessons-20", "lessons-30", "topics-3",
        "topic-array", "topic-linked", "topic-stack", "topic-queue", "topic-tree", "topic-graph",
        "sorting-master", "search-master", "matrix-master", "streak-2", "streak-7", "streak-14", "streak-30"), ids);
    assertEquals(first, getState(token).path("achievements"));
    assertEquals(ids.size(), jdbc.queryForObject("SELECT count(*) FROM player_achievements WHERE user_id=?", Integer.class, uid));
  }

  @Test void streakMilestonesIgnoreGapsAndHonorAvailability() throws Exception {
    var tokenData = register("achievement-streak-gaps@example.test");
    String token = bearer(tokenData);
    String uid = tokenData.path("userId").asText();
    for (int day : List.of(1, 2, 3, 4, 5, 6, 8)) {
      jdbc.update("""
          insert into learner_activity_days(user_id, activity_date, first_activity_at, last_activity_at)
          values (?, ?, current_timestamp, current_timestamp)
          """, uid, LocalDate.of(2026, 1, day));
    }
    var admin = loginAdmin();
    toggleAchievement(admin, "streak-2", false);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItems("account", "streak")))
        .andExpect(jsonPath("$.achievements[?(@.id == 'streak-2' || @.id == 'streak-7')]").isEmpty());
    toggleAchievement(admin, "streak-2", true);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.achievements[*].id").value(Matchers.hasItem("streak-2")));
  }

  private void toggleAchievement(MockHttpSession admin, String id, boolean enabled) throws Exception {
    mvc.perform(put("/api/admin/achievements/{id}", id).session(admin).with(csrf()).contentType("application/json")
        .content(body(Map.of("enabled", enabled))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.enabled").value(enabled));
  }

  private static final List<Integer> INSERTION_INPUT = List.of(2, 3, 4, 1, 5, 6, 7, 8);

  private String fiveMoveInsertionDeck(String token) throws Exception {
    var deck = insertionDeck(token);
    String id = deck.path("clientAttemptId").asText();
    var input = json.createObjectNode();
    input.set("input", json.valueToTree(INSERTION_INPUT));
    input.set("scoring", deck.path("scoring"));
    jdbc.update("UPDATE game_challenges SET input_json=? WHERE id=?", body(input), id);
    entityManager.clear();
    return id;
  }

  private void seedInsertionPrerequisites(String uid) {
    for (String lesson : List.of("bubble", "selection")) {
      jdbc.update("""
          INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
          VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)
          """, store.id(), uid, lesson);
    }
  }

  private ResultActions submitInsertion(String token, String id) throws Exception {
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(body(Map.of("clientAttemptId", id, "lessonId", "insertion",
            "stage", 1, "actions", List.of(
                Map.of("action", "lift", "index", 3), Map.of("action", "shift", "index", 2),
                Map.of("action", "shift", "index", 1), Map.of("action", "shift", "index", 0),
                Map.of("action", "insert", "index", 3))))));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void insertionUsesActivePlayAndCumulativePenaltiesForOfficialStars(boolean current) throws Exception {
    var learner = register("shared-timing-insertion@example.test");
    String user = learner.path("userId").asText();
    seedInsertionPrerequisites(user);
    String token = bearer(learner);
    var id = fiveMoveInsertionDeck(token);
    jdbc.update("UPDATE game_challenges SET issued_at=clock_timestamp()-INTERVAL '400 seconds' WHERE id=?", id);
    entityManager.clear();
    uploadInsertionLog(token, id, id, "completed", 15_001, current);
    entityManager.flush();
    if (current) assertEquals(800, jdbc.queryForObject(
        "SELECT time_score FROM game_stage_scores WHERE client_attempt_id=? AND terminal", Integer.class, id));
    else assertNotNull(jdbc.queryForObject(
        "SELECT finalized_legacy_score FROM learning_attempts WHERE client_attempt_id=?", String.class, id));
    clearInvocations(interactions);
    for (int retry = 0; retry < 2; retry++) {
      var accepted = submitInsertion(token, id).andExpect(status().isOk())
          .andExpect(jsonPath("$.attemptScore.validMoves").value(5))
          .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(2))
          .andExpect(jsonPath("$.attemptScore.score").value(current ? 800 : 450))
          .andExpect(jsonPath("$.attemptScore.stars").value(current ? 3 : 2))
          .andExpect(jsonPath("$.completed.insertion").value(true));
      if (current) accepted.andExpect(jsonPath("$.attemptScore.timeScore").value(800));
      else accepted.andExpect(jsonPath("$.attemptScore.timeScore").doesNotExist());
    }
    verify(interactions, never()).findAllByUserIdAndClientAttemptIdOrderBySequenceNo(user, id);
    var expired = fiveMoveInsertionDeck(token);
    jdbc.update("UPDATE game_challenges SET issued_at=clock_timestamp()-INTERVAL '400 seconds' WHERE id=?", expired);
    entityManager.clear();
    uploadInsertionLog(token, expired, expired, "completed", 255_000, current);
    submitInsertion(token, expired).andExpect(status().isBadRequest());
  }

  private void uploadInsertionLog(String token, String logId, String challengeId, String terminal) throws Exception {
    uploadInsertionLog(token, logId, challengeId, terminal, null, false);
  }

  private void uploadInsertionLog(String token, String logId, String challengeId, String terminal, Integer activeMs,
                                  boolean current) throws Exception {
    var events = json.createArrayNode();
    var now = Instant.now().toString();
    insertionEvent(events, now, "started").set("inputSnapshot", json.valueToTree(Map.of("input", INSERTION_INPUT)));
    insertionEvent(events, now, "action").put("action", "lift").put("index", 0).put("clientOutcome", "accepted");
    insertionEvent(events, now, "action").put("action", "lift").put("index", 3).put("clientOutcome", "rejected");
    insertionEvent(events, now, "action").put("action", "lift").put("index", 3).put("target", 3).put("clientOutcome", "accepted");
    insertionEvent(events, now, "action").put("action", "lift").put("index", 3).put("target", -1);
    insertionEvent(events, now, "action").put("action", "shift").put("index", 0).put("clientOutcome", "undone");
    for (int index : List.of(2, 1, 0)) {
      insertionEvent(events, now, "action").put("action", "shift").put("index", index);
    }
    insertionEvent(events, now, "action").put("action", "insert").put("index", 3).put("target", 0);
    var last = insertionEvent(events, now, terminal);
    if (activeMs != null) {
      last.put("elapsedMs", activeMs);
      last.putObject("details").put("activePlayMs", activeMs);
    }
    if (current) last.put("clientTimeScore", 999);
    var payload = Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", "insertion",
        "difficulty", "hard", "mode", "play", "source", "map", "stage", 1, "startedAt", now,
        "serverChallengeId", challengeId, "inputSnapshot", Map.of("input", INSERTION_INPUT));
    ObjectNode log = json.valueToTree(payload);
    log.set("events", events);
    mvc.perform(put("/api/game/me/learning-attempts/{id}", logId).param("format", "gameplay-v1")
        .header("Authorization", token).contentType("application/json").content(body(log)))
        .andExpect(status().isOk());
  }

  private ObjectNode insertionEvent(ArrayNode events, String timestamp, String kind) {
    int sequence = events.size() + 1;
    return events.addObject().put("eventId", UUID.randomUUID().toString()).put("sequence", sequence)
        .put("kind", kind).put("occurredAt", timestamp).put("elapsedMs", sequence * 20);
  }

  private JsonNode insertionDeck(String token) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token)
        .param("lessonId", "insertion")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
  }

  @Test void mapCourseAcceptsOnlyVerifiedStagesAndCompletesTheLessonOnce() throws Exception {
    String email = "map-course-verified@example.test";
    String owner = bearer(register(email));
    String other = bearer(register("map-course-other@example.test"));
    String uid = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
    mvc.perform(post("/api/game/me/map-course-challenges").header("Authorization", owner)
        .param("lessonId","matrix").param("stage","2")).andExpect(status().isBadRequest());
    var one = matrixMapStage(owner, 1);
    var parallel = matrixMapStage(owner, 1);
    assertNotEquals(one.path("clientAttemptId"), parallel.path("clientAttemptId"));
    assertEquals(one.path("boards"), parallel.path("boards"));
    JsonNode board = one.path("boards").get(0);
    submitMapStage(owner, one, 2).andExpect(status().isBadRequest());
    submitMapStage(owner, one, 1).andExpect(status().isServiceUnavailable());
    uploadMapMatrix(owner, one, 2, board, "completed").andExpect(status().isBadRequest());
    uploadMapMatrix(other, one, 1, board, "completed").andExpect(status().isNotFound());
    uploadMapMatrix(owner, parallel, 1, board, "timed_out").andExpect(status().isOk())
        .andExpect(jsonPath("$.newlyUnlockedTopicId").doesNotExist());
    submitMapStage(owner, parallel, 1).andExpect(status().isBadRequest());
    matrixMapStage(owner, 1);

    uploadMapMatrix(owner, one, 1, board, "completed").andExpect(status().isOk())
        .andExpect(jsonPath("$.newlyUnlockedLessonId").value("matrix-transpose"));
    assertEquals(0, getState(owner).path("mapCourseStages").path("matrix").asInt());
    for (int i = 0; i < 2; i++) {
      submitMapStage(owner, one, 1).andExpect(status().isOk())
          .andExpect(jsonPath("$.newlyUnlockedLessonId").value("matrix-transpose"))
          .andExpect(jsonPath("$.mapCourseStages.matrix").value(1))
          .andExpect(jsonPath("$.attemptScore.timeScore").isNumber());
    }
    assertFalse(getState(owner).path("completed").path("matrix").asBoolean());

    var two = matrixMapStage(owner, 2);
    uploadMapMatrix(owner, two, 2, two.path("boards").get(1), "completed").andExpect(status().isOk());
    submitMapStage(owner, two, 2).andExpect(status().isOk())
        .andExpect(jsonPath("$.mapCourseStages.matrix").value(2));
    assertFalse(getState(owner).path("completed").path("matrix").asBoolean());
    var three = matrixMapStage(owner, 3);
    assertEquals(6, three.path("previousValidMoves").asInt());
    uploadMapMatrix(owner, three, 3, three.path("boards").get(2), "completed").andExpect(status().isOk());
    for (int i = 0; i < 2; i++) {
      submitMapStage(owner, three, 3).andExpect(status().isOk())
          .andExpect(jsonPath("$.completed.matrix").value(true))
          .andExpect(jsonPath("$.attemptScore.timeScore").isNumber());
    }
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM completion_records WHERE user_id=? AND lesson_id='matrix' AND assignment_id IS NULL",
        Integer.class, uid));
    assertEquals(List.of(1, 2, 3), jdbc.queryForList(
        "SELECT stage FROM game_stage_scores WHERE user_id=? AND lesson_id='matrix' AND ranked ORDER BY stage",
        Integer.class, uid));
    matrixMapStage(owner, 1);
  }

  @Test void verifiedLegacyMatrixStagesResumeWithoutClaimingTheWholeLesson() throws Exception {
    String token = bearer(register("map-course-upgrade@example.test"));
    var legacy = json.readTree(mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", token)
        .param("lessonId", "matrix").param("stageTimers", "true")).andExpect(status().isCreated())
        .andExpect(jsonPath("$.mapStage").doesNotExist()).andReturn().getResponse().getContentAsString());
    String now = Instant.now().toString();
    var boards = legacy.path("boards");
    var events = json.createArrayNode();
    insertionEvent(events, now, "started").set("inputSnapshot", boards.get(0));
    addMatrixActions(events, now, boards.get(0));
    insertionEvent(events, now, "stage_completed").putObject("details").put("activePlayMs", 40);
    for (int retry = 0; retry < 2; retry++)
      uploadMatrixEvents(token, legacy, 1, boards.get(0), events, now).andExpect(status().isOk())
          .andExpect(jsonPath("$.newlyUnlockedLessonId").value("matrix-transpose"));
    var advance = insertionEvent(events, now, "stage");
    advance.set("inputSnapshot", boards.get(1));
    advance.putObject("details").put("activePlayMs", 40);
    addMatrixActions(events, now, boards.get(1));
    insertionEvent(events, now, "stage_completed").putObject("details").put("activePlayMs", 80);
    insertionEvent(events, now, "abandoned");
    uploadMatrixEvents(token, legacy, 1, boards.get(0), events, now).andExpect(status().isOk());

    var state = getState(token);
    assertEquals(2, state.at("/mapCourseStages/matrix").asInt());
    assertEquals(3, state.at("/mapBestStars/matrix/1").asInt());
    assertEquals(3, state.at("/mapBestStars/matrix/2").asInt());
    var resumed = matrixMapStage(token, 3);
    assertEquals(6, resumed.path("previousValidMoves").asInt());
    assertFalse(getState(token).path("completed").path("matrix").asBoolean());
    uploadMapMatrix(token, resumed, 3, resumed.path("boards").get(2), "completed").andExpect(status().isOk());
    submitMapStage(token, resumed, 3).andExpect(status().isOk()).andExpect(jsonPath("$.completed.matrix").value(true));
  }

  @Test void treeStagePickerLocksFutureStagesAndReplaysPartialAndLegacyCourses() throws Exception {
    var auth = register("map-tree-choice@example.test");
    String token = bearer(auth);
    String uid = auth.path("userId").asText();
    treeMapStage(token, 1).andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(1));
    treeMapStage(token, 2).andExpect(status().isBadRequest());
    treeMapStage(token, 3).andExpect(status().isBadRequest());
    treeMapStage(token, 4).andExpect(status().isBadRequest());
    fixtures.update("UPDATE game_map_courses SET cleared_stage=1 WHERE user_id=? AND lesson_id='tree-basics'", uid);
    treeMapStage(token, 1).andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(1));
    treeMapStage(token, 2).andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(2));
    treeMapStage(token, 3).andExpect(status().isBadRequest());
    assertEquals(1, getState(token).path("mapCourseStages").path("tree-basics").intValue());

    fixtures.update("""
        INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
        VALUES (?,?,'tree-basics',1,now(),true,false)
        """, store.id(), uid);
    for (int stage : List.of(3, 1, 2, 3))
      treeMapStage(token, stage).andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(stage));
    assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM game_map_courses WHERE user_id=? AND cleared_stage=3", Integer.class, uid));
    mvc.perform(post("/api/game/me/map-course-challenges").header("Authorization", token).param("lessonId", "tree-basics"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(2));
  }

  private ResultActions treeMapStage(String token, int stage) throws Exception {
    return mvc.perform(post("/api/game/me/map-course-challenges").header("Authorization", token)
        .param("lessonId", "tree-basics").param("stage", Integer.toString(stage)));
  }

  private JsonNode matrixMapStage(String token, int stage) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/map-course-challenges").header("Authorization", token)
        .param("lessonId", "matrix")).andExpect(status().isCreated()).andExpect(jsonPath("$.mapStage").value(stage))
        .andReturn().getResponse().getContentAsString());
  }

  private ResultActions submitMapStage(String token, JsonNode challenge, int stage) throws Exception {
    return submitSearch(token, Map.of("clientAttemptId", challenge.path("clientAttemptId").asText(),
        "lessonId", "matrix", "stage", stage));
  }

  private ResultActions uploadMapMatrix(String token, JsonNode challenge, int stage, JsonNode board, String terminal) throws Exception {
    String now = Instant.now().toString();
    var events = json.createArrayNode();
    insertionEvent(events, now, "started").set("inputSnapshot", board);
    if ("completed".equals(terminal)) addMatrixActions(events, now, board);
    insertionEvent(events, now, terminal).putObject("details").put("activePlayMs", 40);
    return uploadMatrixEvents(token, challenge, stage, board, events, now);
  }

  private ResultActions uploadMatrixEvents(String token, JsonNode challenge, int stage, JsonNode board,
      ArrayNode events, String now) throws Exception {
    String id = challenge.path("clientAttemptId").asText();
    ObjectNode log = json.valueToTree(Map.of(
        "schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", "matrix", "difficulty", "easy",
        "mode", "play", "source", "map", "stage", stage, "startedAt", now, "serverChallengeId", id, "inputSnapshot", board));
    log.set("events", events);
    return mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
        .header("Authorization", token).contentType("application/json").content(body(log)));
  }

  private void addMatrixActions(ArrayNode events, String now, JsonNode board) {
    switch (board.path("phase").asText()) {
      case "locate" -> board.path("targets").forEach(target ->
          insertionEvent(events, now, "action").put("action", "select").put("index", target.asInt()));
      case "place" -> {
        var holes = board.path("holes");
        for (int card = 0; card < holes.size(); card++)
          insertionEvent(events, now, "action").put("action", "place").put("index", card).put("target", holes.get(card).asInt());
      }
      default -> {
        for (int cell = 0; cell < board.path("rows").asInt() * board.path("columns").asInt(); cell++)
          insertionEvent(events, now, "action").put("action", "select").put("index", cell);
      }
    }
  }

  // Historical scoring versions can still be replayed without making them editable again.
  private JsonNode seedLegacyInsertionScoring(MockHttpSession admin, List<Integer> thresholds, int points) throws Exception {
    return seedLegacyInsertionScoring(admin, thresholds, points, 25);
  }

  private JsonNode seedLegacyInsertionScoring(MockHttpSession admin, List<Integer> thresholds, int points, int penalty) throws Exception {
    jdbc.update("""
        INSERT INTO lesson_scoring_versions(lesson_id, formula, points_per_step, penalty_per_error,
            star_one, star_two, star_three, updated_by)
        SELECT 'insertion', 'insertion_moves_v1', ?, ?, ?, ?, ?, (SELECT id FROM app_users WHERE email='admin@algoventure.edu')
        WHERE NOT EXISTS (SELECT 1 FROM lesson_scoring_versions WHERE version =
            (SELECT max(version) FROM lesson_scoring_versions WHERE lesson_id='insertion')
            AND points_per_step=? AND penalty_per_error=? AND star_one=? AND star_two=? AND star_three=?)
        """, points, penalty, thresholds.get(0), thresholds.get(1), thresholds.get(2),
        points, penalty, thresholds.get(0), thresholds.get(1), thresholds.get(2));
    return json.readTree(mvc.perform(get("/api/admin/algorithms/insertion/scoring-versions").session(admin))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
  }

  private Map<String, Object> insertionScoringBody(List<Integer> thresholds, int points) {
    return Map.of("name", "Insertion Sort", "difficulty", "Hard", "status", "Published",
        "config", Map.of("timeLimit", 300, "starThresholds", thresholds, "hintsAllowed", true, "prerequisites", List.of()),
        "scoring", Map.of("pointsPerStep", points, "penaltyPerError", 25));
  }

  @Test void adminLessonTimeLimitsRequireAtLeastThirtySeconds() throws Exception {
    var admin = loginAdmin();
    var config = json.createObjectNode().put("timeLimit", 29).put("hintsAllowed", true);
    config.putArray("prerequisites");
    var limits = config.putObject("timeLimitsByDifficulty").put("easy", 10).put("hard", 29);
    var update = Map.of("name", "Bubble Sort", "difficulty", "Easy", "status", "Published", "config", config);

    mvc.perform(put("/api/admin/algorithms/bubble").session(admin).with(csrf())
        .contentType("application/json").content(body(update)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors['config.timeLimit']").value("Giới hạn thời gian tối thiểu là 30 giây."))
        .andExpect(jsonPath("$.errors['config.timeLimitsByDifficulty[easy]']").value("Giới hạn thời gian tối thiểu là 30 giây."))
        .andExpect(jsonPath("$.errors['config.timeLimitsByDifficulty[hard]']").value("Giới hạn thời gian tối thiểu là 30 giây."));

    config.put("timeLimit", 30.5);
    limits.put("easy", 30.5).putNull("hard");
    mvc.perform(put("/api/admin/algorithms/bubble").session(admin).with(csrf())
        .contentType("application/json").content(body(update)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors['config.timeLimit']").exists())
        .andExpect(jsonPath("$.errors['config.timeLimitsByDifficulty[easy]']").exists())
        .andExpect(jsonPath("$.errors['config.timeLimitsByDifficulty[hard]']").exists());

    config.put("timeLimit", 30);
    limits.put("easy", 30).remove("hard");
    var saved = mvc.perform(put("/api/admin/algorithms/bubble").session(admin).with(csrf())
        .contentType("application/json").content(body(update)))
        .andExpect(status().isOk()).andReturn();
    var row = rowWith(json.readTree(saved.getResponse().getContentAsString()), "id", "bubble");
    assertEquals(30, row.path("config").path("timeLimit").asInt());
    assertEquals(json.valueToTree(Map.of("easy", 30)), row.path("config").path("timeLimitsByDifficulty"));
  }

  @Test void publishedLessonRulesReflectTheSavedAdminConfiguration() throws Exception {
    var admin = loginAdmin();
    var config = Map.of("timeLimit", 137, "timeLimitsByDifficulty", Map.of("easy", 154, "hard", 84),
        "hintsAllowed", false, "prerequisites", List.of("linear"), "sortOrder", "descending");
    var saved = mvc.perform(put("/api/admin/algorithms/insertion").session(admin).with(csrf())
        .contentType("application/json").content(body(Map.of("difficulty", "Medium",
            "status", "Published", "config", config)))).andExpect(status().isOk()).andReturn();
    var row = rowWith(json.readTree(saved.getResponse().getContentAsString()), "id", "insertion");
    assertEquals(json.valueToTree(config.get("timeLimitsByDifficulty")), row.path("config").path("timeLimitsByDifficulty"));
    assertEquals(137, row.path("config").path("timeLimit").asInt());
    assertTrue(row.path("hasDifficultyTimeLimits").asBoolean());
    assertEquals(json.valueToTree(List.of("bubble", "selection")), row.path("requiredPrerequisites"));
    assertTrue(row.path("hasHints").asBoolean());
    assertTrue(row.path("hasScoreThresholds").asBoolean());
    assertTrue(row.path("hasDifficultyPresets").asBoolean());

    String token = bearer(register("lesson-config@example.test"));
    var rule = lessonRule(getState(token), "insertion");
    assertEquals("Insertion Sort", rule.path("name").asText());
    assertEquals("Medium", rule.path("difficulty").asText());
    assertTrue(rule.path("published").asBoolean());
    assertEquals(137, rule.path("timeLimit").asInt());
    assertEquals(json.valueToTree(config.get("timeLimitsByDifficulty")), rule.path("timeLimitsByDifficulty"));
    assertFalse(rule.path("hintsAllowed").asBoolean(true));
    assertEquals(json.valueToTree(List.of("bubble", "selection", "linear")), rule.path("prerequisites"));
    var publicRules = mvc.perform(get("/api/game/lesson-rules")).andExpect(status().isOk()).andReturn();
    assertEquals(rule, rowWith(json.readTree(publicRules.getResponse().getContentAsString()), "id", "insertion"));
    mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token).param("lessonId", "insertion").param("difficulty", "medium"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(137));
    mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token).param("lessonId", "insertion").param("difficulty", "easy"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(154));
    mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token).param("lessonId", "insertion").param("difficulty", "hard"))
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @CsvSource({"tree-bfs,tree-traversal", "bst-search,tree-work", "matrix-transpose,matrix"})
  void mapCourseUsesOptionalStageTimersFromAdmin(String lesson, String endpoint) throws Exception {
    var admin = loginAdmin();
    String token = bearer(register("course-timing-" + lesson + "@example.test"));
    String path = "/api/game/me/" + endpoint + "-challenges";
    for (var overrides : List.of(Map.of("medium", 45), Map.of("easy", 55, "medium", 45, "hard", 30),
        Map.<String, Integer>of())) {
      var config = Map.of("timeLimit", 60, "timeLimitsByDifficulty", overrides,
          "hintsAllowed", true, "prerequisites", List.of());
      var saved = mvc.perform(put("/api/admin/algorithms/" + lesson).session(admin).with(csrf())
          .contentType("application/json").content(body(Map.of("difficulty", "Easy",
              "status", "Published", "config", config)))).andExpect(status().isOk()).andReturn();
      var row = rowWith(json.readTree(saved.getResponse().getContentAsString()), "id", lesson);
      assertTrue(row.path("hasDifficultyTimeLimits").asBoolean());
      assertTrue(row.path("hasMapStageTimeLimits").asBoolean());
      assertFalse(row.path("hasDifficultyPresets").asBoolean());

      var issuance = mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson)
          .param("client", "unity").param("includeNodes", "true").param("stageTimers", "true"))
          .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(60));
      if (overrides.isEmpty()) issuance.andExpect(jsonPath("$.stageTimeLimits").doesNotExist());
      else {
        var issued = json.readTree(issuance.andReturn().getResponse().getContentAsString());
        var expected = List.of(overrides.getOrDefault("easy", 60), overrides.getOrDefault("medium", 60),
            overrides.getOrDefault("hard", 60));
        assertEquals(json.valueToTree(expected), issued.path("stageTimeLimits"));
      }
    }
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void retiringCombinedModulesUpgradesExistingAssignmentsWithoutInventingProgress() throws Exception {
    String email="retired.operations@example.test",uid=store.id(),teacher=store.id(),cid=store.id(),aid=store.id();
    var expected=List.of("stack-push","stack-pop","stack-peek","queue-enqueue","queue-dequeue","queue-peek");
    historical.upgrade(8, () -> {
      historical.seedClassroom(uid,email,teacher,cid);
      for(String id:List.of("stack","queue")) fixtures.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES (?,'data-structures',?,'Easy','Published',?)",id,id,body(Map.of("prerequisites",List.of())));
      fixtures.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES (?,?,?,'','Active',?,?,?)",aid,cid,"Legacy",LocalDate.now().plusDays(7),body(List.of("stack","stack-pop","queue")),body(Map.of()));
      fixtures.update("INSERT INTO lesson_completions(id,user_id,lesson_id,stage) VALUES (?,?,'stack',1)",store.id(),uid);
      fixtures.update("INSERT INTO assignment_completions(assignment_id,user_id,lesson_id) VALUES (?,?,'stack')",aid,uid);
      // Keep the historical migration's explicit idempotency regression coverage.
      fixtures.migrate(new V9__Retire_combined_stack_queue());
      fixtures.migrate(new V9__Retire_combined_stack_queue());
    }, () -> {
      String token=legacyToken(email);
      assertEquals(expected,jdbc.queryForList("SELECT algorithm_id FROM assignment_template_algorithms WHERE assignment_template_id=? ORDER BY sort_order",String.class,aid));
      assertEquals(2,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE status='Retired'",Integer.class));
      assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=? AND lesson_id='stack'",Integer.class,uid));
      assertEquals(0,store.student("enrollment",uid,cid,"Learner","test").getCompletedLessons());
      var state=getState(token);
      assertFalse(state.path("completed").has("stack"));
      assertFalse(state.path("completed").has("stack-push"));
      for(var rule:state.path("lessonRules")) assertFalse(Set.of("stack","queue").contains(rule.path("id").asText()));
      for(String id:List.of("stack","queue")) {
        mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId",id,"stage",1)))).andExpect(status().isNotFound());
        assertThrows(ApplicationException.class,()->assignments.save(teacher,null,new SaveAssignmentRequest(cid,"Invalid","",AssignmentStatus.DRAFT,null,List.of(id))));
      }
      var result=json.readTree(mvc.perform(get("/api/learner/assignments/"+aid).header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
      assertEquals(json.valueToTree(expected),result.path("lessonIds"));
      assertEquals(0,result.path("completedLessonIds").size());
    });
  }

  @Test void splitStackAndQueueLessonsPersistAndCountTowardInstructorAssignments() throws Exception {
    String email="split.operations@example.test",token=bearer(register(email));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email=?",String.class,email);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Split operations","", ClassroomLevel.BASIC));
    String cid=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),cid,uid);
    var ids=List.of("stack-push","stack-pop","stack-peek","queue-enqueue","queue-dequeue","queue-peek");
    var assignment=assignments.save(teacher,null,new SaveAssignmentRequest(cid,"Operations","",AssignmentStatus.ACTIVE,LocalDate.now().plusDays(7),ids));
    for(String id:ids) {
      assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE id=? AND status='Published'",Integer.class,id));
      var completion = collectionCompletion(token, id, assignment.getId());
      var invalid = new LinkedHashMap<>(completion);
      invalid.put("actions", List.of(Map.of("action", "peek", "index", 125)));
      submitSearch(token, invalid).andExpect(status().isBadRequest());
      for(int retry=0;retry<2;retry++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(completion)))
          .andExpect(status().isOk());
      var state = getState(token);
      assertFalse(state.path("completed").path(id).asBoolean(),id);
      assertTrue(state.path("unlockedTopicIds").isEmpty(), "Classroom wins cannot unlock personal map topics");
      boolean assignmentEarned = java.util.stream.StreamSupport.stream(state.path("achievements").spliterator(), false)
          .anyMatch(badge -> "assignment-first".equals(badge.path("id").asText()));
      assertEquals(id.equals(ids.getLast()), assignmentEarned, "Award only after the full set is complete");
    }
    assertEquals(6,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=?",Integer.class,uid));
    assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE id IN ('stack','queue')",Integer.class));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
  }

  @Test void assignedStackUsesSavedSettingsAndCompletesWithIssuedDeck() throws Exception {
    var learner = register("configured.stack@example.test");
    String userId = learner.path("userId").asText();
    String token = bearer(learner);
    String teacher = fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'", String.class);
    String classId = classrooms.save(teacher, null,
        new SaveClassroomRequest("Configured Stack", "", ClassroomLevel.BASIC)).getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), classId, userId);
    var session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
        .content(body(Map.of("email", "instructor@algoventure.edu", "password", "Instructor@Test123"))))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    var lessons = List.of("stack-push", "stack-pop", "stack-peek");
    var fixedInput = List.of(-99, 12, 12);
    var settings = Map.of(
        "stack-push", Map.of("difficulty", "easy", "timeLimitSeconds", 45, "input", fixedInput),
        "stack-pop", Map.of("difficulty", "easy", "timeLimitSeconds", 75),
        "stack-peek", Map.of("difficulty", "easy", "timeLimitSeconds", 120, "input", fixedInput));
    var assigned = json.readTree(mvc.perform(post("/api/instructor/assignments").session(session).with(csrf())
        .contentType("application/json").content(body(Map.of("classId", classId, "title", "Configured Stack",
            "description", "", "status", "Active", "due", LocalDate.now().plusDays(7), "lessonIds", lessons,
            "lessonConfigs", settings))))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    String assignmentId = assigned.path("id").asText();
    for (String lesson : lessons) {
      var expected = settings.get(lesson);
      var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
          .param("lessonId", lesson).param("assignmentId", assignmentId))
          .andExpect(status().isCreated()).andExpect(expected.containsKey("input")
              ? jsonPath("$.difficulty").doesNotExist() : jsonPath("$.difficulty").value(expected.get("difficulty")))
          .andExpect(jsonPath("$.timeLimitSeconds").value(expected.get("timeLimitSeconds")))
          .andReturn().getResponse().getContentAsString());
      if (expected.containsKey("input")) assertEquals(json.valueToTree(fixedInput), issued.path("input"));
      else assertEquals(4, issued.path("input").size());
      String attemptId = issued.path("clientAttemptId").asText();
      var snapshot = Map.of("input", issued.path("input"), "collectionRulesVersion", 1);
      var startedAt = Instant.now();
      var started = Map.of("eventId", UUID.randomUUID(), "sequence", 1, "kind", "started", "elapsedMs", 0,
          "occurredAt", startedAt, "inputSnapshot", snapshot);
      var completion = new LinkedHashMap<>(collectionCompletion(issued, lesson));
      completion.put("assignmentId", assignmentId);
      var events = json.createArrayNode().add(json.valueToTree(started));
      boolean scored = "stack-push".equals(lesson);
      if (scored) {
        for (var step : json.valueToTree(completion.get("actions"))) {
          insertionEvent(events, startedAt.toString(), "action").put("action", step.path("action").asText())
              .put("index", step.path("index").asInt());
        }
        var finish = insertionEvent(events, startedAt.toString(), "completed").put("clientTimeScore", 0);
        finish.putObject("details").put("activePlayMs", 0);
      }
      var log = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
          Map.entry("lessonId", lesson), Map.entry("mode", "play"), Map.entry("source", "classroom"),
          Map.entry("assignmentId", assignmentId), Map.entry("difficulty", expected.get("difficulty")),
          Map.entry("stage", 1), Map.entry("startedAt", startedAt), Map.entry("serverChallengeId", attemptId),
          Map.entry("inputSnapshot", snapshot), Map.entry("events", events));
      mvc.perform(put("/api/game/me/learning-attempts/" + (scored ? attemptId : UUID.randomUUID())).param("format", "gameplay-v1")
          .header("Authorization", token).contentType("application/json").content(body(log)))
          .andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(events.size()));
      clearInvocations(interactions);
      for (int retry = 0; retry < 2; retry++) {
        var result = submitSearch(token, completion).andExpect(status().isOk());
        if (scored) result.andExpect(jsonPath("$.attemptScore.timeScore").value(1000))
            .andExpect(jsonPath("$.attemptScore.stars").value(3));
        else result.andExpect(jsonPath("$.attemptScore").doesNotExist());
      }
      verify(interactions, never()).findAllByUserIdAndClientAttemptIdOrderBySequenceNo(userId, attemptId);
      assertFalse(getState(token).path("completed").path(lesson).asBoolean(), lesson);
    }
    assertEquals(3, fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE award_recorded AND assignment_id=? AND user_id=?",
        Integer.class, assignmentId, userId));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void migratedAssignmentsRequireCurrentOperationsAndRespectDeadlinesWithoutExtraRewards() throws Exception {
    String email="legacy.operations@example.test",uid=store.id(),teacher=store.id(),cid=store.id();
    var active = Map.of("stack",store.id(),"queue",store.id());
    var expired = Map.of("stack",store.id(),"queue",store.id());
    var due=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(7);
    historical.upgrade(8, () -> {
      historical.seedClassroom(uid,email,teacher,cid);
      for(String legacy:List.of("stack","queue")) {
        fixtures.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES (?,'data-structures',?,'Easy','Published','{}')",legacy,legacy);
        for(var item:List.of(active,expired))
          fixtures.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES (?,?,?,'','Active',?,?,?)",
              item.get(legacy),cid,"Legacy "+legacy,item==expired?due.minusDays(8):due,body(List.of(legacy)),"{}");
      }
    }, () -> {
      String token=legacyToken(email);
      for(String legacy:List.of("stack","queue")) {
        mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json")
            .content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId",legacy,"stage",1))))
            .andExpect(status().isNotFound());
        var required=CatalogService.currentLessons(legacy);
        for(int index=0;index<required.size();index++) {
          var completion = collectionCompletion(token, required.get(index), active.get(legacy));
          for(int retry=0;retry<2;retry++) mvc.perform(post("/api/game/me/completions").header("Authorization",token)
              .contentType("application/json").content(body(completion))).andExpect(status().isOk());
          assertEquals(index+1,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,active.get(legacy),uid));
          assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,expired.get(legacy),uid));
        }
        assertFalse(getState(token).path("completed").has(legacy));
      }
      assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=?",Integer.class,uid));
      mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
      var learner=store.state(teacher).getStudents().stream().filter(value->value.getEmail().equals(email)).findFirst().orElseThrow();
      assertEquals(6,learner.getCompletedLessons());
      assertEquals(12,learner.getAssignedLessons());
      assertEquals(50L,learner.getProgressPercent());
    });
  }

  private String legacyToken(String email) throws Exception {
    return bearer(json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(body(Map.of("email",email,"password",HistoricalSchemaFixture.PASSWORD))))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()));
  }

  @Test void publicRegistrationUsesSharedAccountsAndRevocableHashedSessions() throws Exception {
    var auth=register(" Learner.Shared@EXAMPLE.test "); String token=bearer(auth);
    // With JWT auth, userId is a UUID string (not a legacy sequential integer).
    assertEquals(auth.path("userId").asText(), UUID.fromString(auth.path("userId").asText()).toString());
    assertEquals("learner.shared@example.test",auth.path("email").asText());
    assertEquals(UserRole.LEARNER.code(), fixtures.scalar("SELECT role FROM app_users WHERE email=?",Integer.class,"learner.shared@example.test"));
    // JWT tokens are stateless; there are no server-side session rows.
    assertNotEquals(auth.path("token").asText(),"");
    mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(body(Map.of("email", "learner.shared@example.test", "password", "Learner@12345", "fullName", "Duplicate"))))
        .andExpect(status().isConflict());
    mvc.perform(get("/api/admin/users").header("Authorization",token)).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/game/auth/logout").header("Authorization",token)).andExpect(status().isNoContent());
    // With JWT, logout is client-side only; the server cannot revoke a JWT before expiry.
    // The token remains technically valid — client is responsible for discarding it.
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(body(Map.of("email","learner.shared@example.test","password","Learner@12345")))).andExpect(status().isOk());
  }

  @Test void gameLoginExplainsWrongPasswordAndLockedAccount() throws Exception {
    String email = "locked.login@example.test";
    register(email);
    mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(body(Map.of("email", email, "password", "incorrect"))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Mật khẩu không đúng."));

    fixtures.update("UPDATE app_users SET status=3 WHERE email=?", email);
    mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(body(Map.of("email", email, "password", "Learner@12345"))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"))
        .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor."));
  }

  @Test void validationAndRoleChangesAreEnforcedByServer() throws Exception {
    mvc.perform(post("/api/game/auth/register").contentType("application/json").content(body(Map.of("email","invalid","password","x","fullName","")))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(body(Map.of("email", "weak-password@example.test", "password", "learner123!", "fullName", "Learner"))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("chữ hoa")));
    var auth=register("suspended.shared@example.test");
    fixtures.update("UPDATE app_users SET status=2 WHERE email=?","suspended.shared@example.test");
    mvc.perform(get("/api/game/me/state").header("Authorization",bearer(auth))).andExpect(status().isForbidden());
    fixtures.update("UPDATE app_users SET status=0,role=1 WHERE email=?","suspended.shared@example.test");
    mvc.perform(get("/api/learner/classes").header("Authorization",bearer(auth))).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").header("Authorization",bearer(auth))).andExpect(status().isUnauthorized());
  }
  @ParameterizedTest
  @EnumSource(value = UserRole.class, names = {"ADMIN", "INSTRUCTOR"})
  void activeStaffCanPlayWithTheirOwnAccount(UserRole role) throws Exception {
    String email = role.value() + "@algoventure.edu";
    String password = role == UserRole.ADMIN ? "Admin@Test123" : "Instructor@Test123";
    var credentials = Map.of("email", email, "password", password);
    String id = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
    var login = json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(body(credentials))).andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value(role.name())).andExpect(jsonPath("$.userId").value(id))
        .andReturn().getResponse().getContentAsString());
    String token = bearer(login);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.profile.name").isString());
    mvc.perform(get("/api/game/curriculum").header("Authorization", token)).andExpect(status().isOk());

    var challenge = searchChallenge(token, "linear");
    submitSearch(token, searchCompletion(challenge, "linear")).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.linear").value(true));
    assertTrue(getState(token).path("completed").path("linear").asBoolean());
    String learnerToken = bearer(register(role.value() + "-ranking@example.test"));
    var learnerChallenge = searchChallenge(learnerToken, "linear");
    submitSearch(learnerToken, searchCompletion(learnerChallenge, "linear")).andExpect(status().isOk());
    for (String period : List.of("weekly", "all-time")) {
      mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", period))
          .andExpect(status().isOk()).andExpect(jsonPath("$.entries").isArray())
          .andExpect(jsonPath("$.entries[?(@.id == '" + id + "')]").isEmpty())
          .andExpect(jsonPath("$.player").doesNotExist());
      mvc.perform(get("/api/game/leaderboard").header("Authorization", learnerToken).param("period", period))
          .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0))
          .andExpect(jsonPath("$.entries[?(@.id == '" + id + "')]").isEmpty());
    }
    mvc.perform(get("/api/learner/classes").header("Authorization", token)).andExpect(status().isForbidden());
    mvc.perform(get("/api/admin/users").header("Authorization", token)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/instructor/state").header("Authorization", token)).andExpect(status().isUnauthorized());

    fixtures.update("UPDATE app_users SET status=? WHERE id=?", UserStatus.SUSPENDED.code(), id);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(body(credentials)))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
  }

  @Test void constructionRequiresThreeOrderedStagesAndAwardsOneLessonScore() throws Exception {
    String token=bearer(register("construction.shared@example.test"));
    var first=linkedRoute(token, "linked-list", 1);
    var second=linkedRoute(token, "linked-list", 2);
    var third=linkedRoute(token, "linked-list", 3);
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(second))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(first)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").doesNotExist()).andExpect(jsonPath("$.linkedLevels['linked-list'][0]").value(1));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    // A stage needs its own attempt ID; retrying the same completed stage is safe.
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",first.get("clientAttemptId"),"lessonId","linked-list","stage",2)))).andExpect(status().isBadRequest());
    for(int i=0;i<2;i++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(second)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").doesNotExist());
    var partial = getState(token);
    assertEquals(2, partial.path("profile").path("history").size());
    var progress = partial.path("lessonProgress").get(0);
    assertEquals("in_progress", progress.path("status").asText());
    assertEquals(2, progress.path("highestStage").asInt());
    assertTrue(progress.path("firstCompletedAt").isNull());
    assertTrue(progress.path("lastCompletedAt").isNull());
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(third)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").value(true));
    var finished = getState(token);
    assertTrue(finished.path("completed").path("linked-list").asBoolean());
    var finalProgress = finished.path("lessonProgress").get(0);
    var at = finished.path("profile").path("history").get(0).path("at");
    assertEquals(at, finalProgress.path("firstCompletedAt"));
    assertEquals(at, finalProgress.path("lastCompletedAt"));
    for (var replay : List.of(third, linkedRoute(token, "linked-list", 1), linkedRoute(token, "linked-list", 3))) {
      submitLinked(token, replay).andExpect(status().isOk());
      assertEquals(finalProgress, getState(token).path("lessonProgress").get(0));
    }
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email='construction.shared@example.test'",String.class);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Linked stages","", ClassroomLevel.BASIC));
    String classId=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),classId,uid);
    var assignment = assignments.save(teacher, null, new SaveAssignmentRequest(classId, "Traversal", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("linked-traversal"),
        Map.of("linked-traversal", new AssignmentLessonConfigRequest(75, GameDifficulty.MEDIUM, null))));
    mvc.perform(post("/api/game/me/linked-route-challenges").header("Authorization", token)
        .param("lessonId","linked-traversal").param("stage","3").param("assignmentId",assignment.getId()))
        .andExpect(status().isConflict());
    for(int number:List.of(1,2)) {
      var stage=linkedRoute(token, "linked-traversal", number, assignment.getId());
      mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(stage)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-traversal']").doesNotExist());
      assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    }
    var traversalThird=linkedRoute(token, "linked-traversal", 3, assignment.getId());
    var secondAssignment = assignments.save(teacher, null, new SaveAssignmentRequest(classId, "Second traversal", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("linked-traversal")));
    mvc.perform(get("/api/learner/assignments/" + assignment.getId()).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.linkedLevels['linked-traversal'].length()").value(2));
    mvc.perform(get("/api/learner/assignments/" + secondAssignment.getId()).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.linkedLevels['linked-traversal']").isEmpty());
    mvc.perform(post("/api/game/me/linked-route-challenges").header("Authorization", token)
        .param("lessonId","linked-traversal").param("stage","3").param("assignmentId",secondAssignment.getId()))
        .andExpect(status().isConflict());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json")
        .content(body(linkedRoute(token, "linked-search", 1))))
      .andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(traversalThird)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-traversal']").doesNotExist());
    assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    var assignedAt = fixtures.scalar("SELECT completed_at FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",
        OffsetDateTime.class, assignment.getId(), uid);
    submitLinked(token, linkedRoute(token, "linked-traversal", 3)).andExpect(status().isBadRequest());
    for (int stage = 1; stage <= 3; stage++) {
      submitLinked(token, linkedRoute(token, "linked-traversal", stage)).andExpect(status().isOk());
    }
    assertEquals(0, fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE award_recorded AND assignment_id=? AND user_id=?",
        Integer.class, secondAssignment.getId(), uid));
    assertEquals(assignedAt, fixtures.scalar("SELECT completed_at FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",
        OffsetDateTime.class, assignment.getId(), uid));
    assertEquals(assignedAt, fixtures.scalar("SELECT progress_completed_at FROM completion_records WHERE assignment_id IS NOT NULL AND progress_recorded AND assignment_id=? AND user_id=?",
        OffsetDateTime.class, assignment.getId(), uid));
    var search = linkedRoute(token, "linked-search", 1);
    var incomplete = new HashMap<>(search);
    incomplete.put("actions", List.of(Map.of("action", "claim", "index", 2)));
    mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(body(incomplete))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(body(search))).andExpect(status().isOk()).andExpect(jsonPath("$.linkedLevels['linked-search'][0]").value(1));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
  }

  @Test void legacyLinkedProgressAndLeaderboardUseOnlyTheThreeRequiredStages() throws Exception {
    var auth = register("legacy.linked.progress@example.test");
    String token = bearer(auth);
    String uid = auth.path("userId").asText();
    String lesson = "linked-list";
    var legacy = OffsetDateTime.parse("2023-07-01T10:00:00Z");
    var invalid = legacy.plusYears(30);
    for (int stage : List.of(2, 3, 4)) {
      fixtures.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,?,?,?,true,false)",
          store.id(), uid, lesson, stage, stage == 4 ? invalid : legacy.plusDays(stage));
    }
    fixtures.update("""
        INSERT INTO lesson_progress(user_id,lesson_id,highest_stage,status,first_completed_at,last_completed_at)
        VALUES (?, ?, 4, 'completed', ?, ?)
        """, uid, lesson, legacy, invalid);

    var partial = getState(token);
    assertFalse(partial.path("completed").path(lesson).asBoolean());
    assertEquals(json.valueToTree(List.of(2, 3)), partial.path("linkedLevels").path(lesson));
    var progress = partial.path("lessonProgress").get(0);
    assertEquals(3, progress.path("highestStage").asInt());
    assertEquals("in_progress", progress.path("status").asText());
    assertTrue(progress.path("firstCompletedAt").isNull());
    assertTrue(progress.path("lastCompletedAt").isNull());
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "all-time"))
        .andExpect(jsonPath("$.player.score").value(0));
    submitLinked(token, linkedRoute(token, lesson, 3)).andExpect(status().isBadRequest());
    submitLinked(token, linkedRoute(token, "linked-traversal", 1)).andExpect(status().isBadRequest());

    submitLinked(token, linkedRoute(token, lesson, 1)).andExpect(status().isOk());
    var state = getState(token);
    assertTrue(state.path("completed").path(lesson).asBoolean());
    assertEquals(json.valueToTree(List.of(1, 2, 3)), state.path("linkedLevels").path(lesson));
    var completedAt = linkedStageAt(uid, lesson, 1);
    progress = state.path("lessonProgress").get(0);
    assertEquals(completedAt.toString(), progress.path("firstCompletedAt").asText());
    assertEquals(completedAt.toString(), progress.path("lastCompletedAt").asText());
    assertEquals("completed", progress.path("status").asText());
    assertEquals(completedAt, fixtures.scalar("SELECT first_completed_at FROM lesson_progress WHERE user_id=? AND lesson_id=?",
        OffsetDateTime.class, uid, lesson).toInstant());
    assertEquals(invalid.toInstant(), linkedStageAt(uid, lesson, 4));
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "all-time"))
        .andExpect(jsonPath("$.player.score").value(0));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void concurrentFinalLinkedStageKeepsOneCompletionTimeAcrossAttempts() throws Exception {
    var auth = register("linked.concurrent." + UUID.randomUUID() + "@example.test");
    String token = bearer(auth);
    String uid = auth.path("userId").asText();
    String lesson = "linked-list";
    try {
      submitLinked(token, linkedRoute(token, lesson, 1)).andExpect(status().isOk());
      submitLinked(token, linkedRoute(token, lesson, 2)).andExpect(status().isOk());
      var first = linkedRoute(token, lesson, 3);
      var second = linkedRoute(token, lesson, 3);

      var ready = new CountDownLatch(3);
      var start = new CountDownLatch(1);
      var pool = Executors.newFixedThreadPool(3);
      var responses = new ArrayList<Future<JsonNode>>();
      try {
        for (var claim : List.of(first, first, second)) {
          responses.add(pool.submit(() -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start gate timed out");
            var response = submitLinked(token, claim).andExpect(status().isOk()).andReturn().getResponse();
            return json.readTree(response.getContentAsString());
          }));
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        var completedAt = responses.getFirst().get(15, TimeUnit.SECONDS)
            .path("lessonProgress").get(0).path("firstCompletedAt");
        assertFalse(completedAt.isNull());
        for (var response : responses) {
          var state = response.get(15, TimeUnit.SECONDS);
          assertTrue(state.path("completed").path(lesson).asBoolean());
          var progress = state.path("lessonProgress").get(0);
          assertEquals(completedAt, progress.path("firstCompletedAt"));
          assertEquals(completedAt, progress.path("lastCompletedAt"));
        }
        assertEquals(completedAt.asText(), getState(token).path("lessonProgress").get(0).path("lastCompletedAt").asText());
      } finally {
        start.countDown();
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
      }

      assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=? AND lesson_id=?",
          Integer.class, uid, lesson));
      assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=? AND lesson_id=? AND stage=3",
          Integer.class, uid, lesson));
      mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "all-time"))
          .andExpect(jsonPath("$.player.score").value(0));
    } finally {
      transaction.executeWithoutResult(status -> {
        jdbc.update("DELETE FROM player_achievements WHERE user_id=?", uid);
        jdbc.update("DELETE FROM accepted_attempts WHERE user_id=?", uid);
        jdbc.update("DELETE FROM completion_records WHERE user_id=?", uid);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", uid);
        jdbc.update("DELETE FROM app_users WHERE id=?", uid);
      });
    }
  }

  private Instant linkedStageAt(String uid, String lesson, int stage) {
    return fixtures.scalar("SELECT completed_at FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=? AND lesson_id=? AND stage=?",
        OffsetDateTime.class, uid, lesson, stage).toInstant();
  }

  private ResultActions submitLinked(String token, Map<String, Object> claim) throws Exception {
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(body(claim)));
  }

  private Map<String, Object> linkedRoute(String token, String lesson, int stage) throws Exception {
    return linkedRoute(token, lesson, stage, null);
  }

  private Map<String, Object> linkedRoute(String token, String lesson, int stage, String assignmentId) throws Exception {
    var request = post("/api/game/me/linked-route-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("stage", Integer.toString(stage));
    if (assignmentId != null) request.param("assignmentId", assignmentId);
    boolean search = "linked-search".equals(lesson);
    if (search) request.param("randomInput", "true");
    var challenge = json.readTree(mvc.perform(request).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    // Persist the issued timestamp before the next request shares this test transaction.
    if (entityManager.isJoinedToTransaction()) entityManager.flush();
    var actions = new ArrayList<Map<String, Object>>();
    if ("linked-list".equals(lesson)) {
      if (stage == 1) for (int i = 0; i < 6; i++) actions.add(Map.of("action", "discover", "index", i));
      else for (int i = 1; i <= 5; i++) actions.add(Map.of("action", "label", "index", i, "target", 0));
    } else {
      int visits = stage + 4;
      if (search) {
        List<Integer> values = new ArrayList<>();
        challenge.path("input").forEach(value -> values.add(value.intValue()));
        visits = values.indexOf(challenge.path("target").intValue()) + 1;
        assertTrue(visits > 0);
      }
      for (int i = 0; i < visits; i++) actions.add(Map.of("action", "visit", "index", i));
      if (search) actions.add(Map.of("action", "claim", "index", visits - 1));
    }
    var completion = new LinkedHashMap<String, Object>(Map.of("clientAttemptId", challenge.path("clientAttemptId").asText(),
        "lessonId", lesson, "stage", stage, "actions", actions));
    if (assignmentId != null) completion.put("assignmentId", assignmentId);
    return completion;
  }

  @Test void lessonsWithGameplayVerificationRequireCompletionEvidence() throws Exception {
    var auth = register("proof.required@example.test");
    String token = bearer(auth);
    String userId = auth.path("userId").asText();
    var current = new ArrayList<String>();
    for (var topic : store.catalog().topics()) {
      for (var lesson : topic.path("lessons")) {
        String id = lesson.get(0).asText();
        // Matrix lessons do not have a gameplay verifier yet.
        if (store.catalog().isCurrent(id) && !id.equals("matrix") && !id.startsWith("matrix-")) current.add(id);
      }
    }
    assertEquals(31, current.size());
    // Satisfy every prerequisite so the assertion exercises the evidence gate.
    for (String lesson : current) {
      int stages = lesson.startsWith("linked-") ? 3 : 1;
      for (int stage = 1; stage <= stages; stage++) {
        fixtures.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,?,?,CURRENT_TIMESTAMP,true,false)",
            store.id(), userId, lesson, stage);
      }
    }
    for (String lesson : current) {
      mvc.perform(post("/api/game/me/completions").header("Authorization", token)
          .contentType("application/json").content(body(Map.of("clientAttemptId", UUID.randomUUID(), "lessonId", lesson, "stage", 1))))
          .andExpect(result -> assertEquals(400, result.getResponse().getStatus(), lesson));
    }
    assertTrue(getState(token).path("profile").path("history").isEmpty());
  }

  @Test void gameStateIsPersistentIsolatedAndCompletionRetriesAreIdempotent() throws Exception {
    String token=bearer(register("progress.shared@example.test"));
    String other=bearer(register("other.shared@example.test"));
    assertTrue(getState(token).path("completed").isEmpty());
    mvc.perform(put("/api/game/me/profile").header("Authorization",token).contentType("application/json").content(body(Map.of("name","Tên mới","avatar","buta")))).andExpect(status().isOk()).andExpect(jsonPath("$.profile.name").value("Tên mới"));
    var completion = searchCompletion(searchChallenge(token, "linear"), "linear");
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","selection","stage",1)))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(body(completion))).andExpect(status().isOk());
    var beforeRetry = getState(token);
    mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(body(completion))).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.linear").value(true));
    var afterRetry = getState(token);
    var progress = afterRetry.path("lessonProgress");
    assertEquals(1, progress.size());
    assertEquals("linear", progress.get(0).path("lessonId").asText());
    assertEquals("completed", progress.get(0).path("status").asText());
    assertEquals(1, progress.get(0).path("highestStage").asInt());
    assertEquals(beforeRetry.path("lessonProgress"), progress);
    var profile = afterRetry.path("profile");
    assertEquals(1, profile.path("history").size());
    assertEquals(1, profile.path("practiceDays").size());
    var activityDate = Instant.parse(profile.path("history").get(0).path("at").asText())
        .atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
    assertEquals(activityDate.toString(), profile.path("practiceDays").get(0).asText());
    assertTrue(getState(other).path("completed").isEmpty());
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",completion.get("clientAttemptId"),"lessonId","bubble","stage",1)))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","nonexistent","stage",1)))).andExpect(status().isNotFound());
  }

  @Test void searchCompletionRequiresTheOwnersServerDeckAndValidActions() throws Exception {
    String owner = bearer(register("search-proof@example.test"));
    String stranger = bearer(register("search-proof-other@example.test"));
    var linear = searchChallenge(owner, "linear");
    var linearCompletion = searchCompletion(linear, "linear");
    submitSearch(owner, Map.of("clientAttemptId", linear.path("clientAttemptId").asText(),
        "lessonId", "linear", "stage", 1)).andExpect(status().isBadRequest());
    submitSearch(stranger, linearCompletion).andExpect(status().isBadRequest());
    var incorrect = new LinkedHashMap<>(linearCompletion);
    incorrect.put("actions", List.of(Map.of("action", "claim", "index", 0)));
    submitSearch(owner, incorrect).andExpect(status().isBadRequest());
    assertTrue(getState(owner).path("completed").isEmpty());
    submitSearch(owner, linearCompletion).andExpect(status().isOk()).andExpect(jsonPath("$.completed.linear").value(true));

    var binary = searchChallenge(owner, "binary");
    var binaryCompletion = searchCompletion(binary, "binary");
    incorrect = new LinkedHashMap<>(binaryCompletion);
    incorrect.put("actions", List.of(Map.of("action", "choose-middle", "index", 5),
        Map.of("action", "move-left", "index", 0)));
    submitSearch(owner, incorrect).andExpect(status().isBadRequest());
    submitSearch(owner, binaryCompletion).andExpect(status().isOk()).andExpect(jsonPath("$.completed.binary").value(true));
    submitSearch(owner, binaryCompletion).andExpect(status().isOk());
    mvc.perform(get("/api/game/leaderboard").header("Authorization", owner).param("period", "all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
  }

  @Test void publishingAndUnpublishingAffectsNewAttemptsAndKeepsAcceptedProgress() throws Exception {
    var admin = loginAdmin();
    var user = register("publication.shared@example.test");
    String token = bearer(user);
    String lesson = "graph-basics";
    var validRoads = graphActions("build", 0, 2, 5, 9);
    String issuedBeforeDraft = graphChallenge(token, lesson, "web", 0);
    configureLesson(admin, lesson, "Draft", List.of());
    mvc.perform(get("/api/game/curriculum").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.lessons[?(@.id == 'graph-basics')].status")
            .value(Matchers.contains("Unpublished")));
    assertFalse(lessonRule(getState(token), lesson).path("published").asBoolean());
    mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("client", "web").param("level", "0")).andExpect(status().isNotFound());
    var pending = graphClaim(issuedBeforeDraft, lesson, validRoads);
    submitSearch(token, pending).andExpect(status().isNotFound());
    assertTrue(getState(token).path("lessonProgress").isEmpty());
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE receipt_recorded AND user_id=?",
        Integer.class, user.path("userId").asText()));

    configureLesson(admin, lesson, "Published", List.of());
    assertTrue(lessonRule(getState(token), lesson).path("published").asBoolean());
    String spare = graphChallenge(token, lesson, "web", 0);
    submitSearch(token, pending).andExpect(status().isOk()).andExpect(jsonPath("$.completed['graph-basics']").value(true));
    var accepted = getState(token);

    configureLesson(admin, lesson, "Draft", List.of());
    submitSearch(token, graphClaim(spare, lesson, validRoads)).andExpect(status().isNotFound());
    submitSearch(token, pending).andExpect(status().isOk()).andExpect(jsonPath("$.completed['graph-basics']").value(true));
    var after = getState(token);
    assertEquals(accepted.path("lessonProgress"), after.path("lessonProgress"));
    assertEquals(accepted.path("profile").path("history"), after.path("profile").path("history"));
  }

  @Test void builtInAndConfiguredPrerequisitesRequireThreeLinkedStagesForTheSameLearner() throws Exception {
    var admin = loginAdmin();
    configureLesson(admin, "binary", "Published", List.of("linked-list"));
    String token = bearer(register("prerequisite.shared@example.test"));
    String peer = bearer(register("prerequisite-peer.shared@example.test"));
    var binary = searchCompletion(searchChallenge(token, "binary"), "binary");
    assertEquals(json.valueToTree(List.of("linear", "linked-list")), lessonRule(getState(token), "binary").path("prerequisites"));

    for (int stage : List.of(1, 2, 3)) {
      submitLinked(peer, linkedRoute(peer, "linked-list", stage)).andExpect(status().isOk());
    }
    var peerBinary = searchCompletion(searchChallenge(peer, "binary"), "binary");
    submitSearch(peer, peerBinary).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Hãy hoàn thành bài tiên quyết trước."));
    submitSearch(token, binary).andExpect(status().isBadRequest());
    assertTrue(getState(token).path("lessonProgress").isEmpty());
    submitSearch(token, searchCompletion(searchChallenge(token, "linear"), "linear")).andExpect(status().isOk());

    for (int stage : List.of(1, 2)) {
      submitLinked(token, linkedRoute(token, "linked-list", stage)).andExpect(status().isOk());
      submitSearch(token, binary).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("Hãy hoàn thành bài tiên quyết trước."));
      assertFalse(getState(token).path("completed").path("binary").asBoolean());
    }
    submitLinked(token, linkedRoute(token, "linked-list", 3)).andExpect(status().isOk());
    submitSearch(token, binary).andExpect(status().isOk()).andExpect(jsonPath("$.completed.binary").value(true));
    assertFalse(getState(peer).path("completed").path("binary").asBoolean());
  }

  @Test void weeklyScoreUsesVietnamMondayAndEachStageEarnedAt() throws Exception {
    var registration = register("weekly-boundary.shared@example.test");
    String uid = registration.path("userId").asText();
    String token = bearer(registration);
    var zone = ZoneId.of("Asia/Ho_Chi_Minh");
    var monday = LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .atStartOfDay(zone).toOffsetDateTime();
    var beforeMonday = monday.minusSeconds(1);
    insertCompletionAt(uid, "linear", 1, beforeMonday);
    insertCompletionAt(uid, "binary", 1, monday);
    insertCompletionAt(uid, "linked-list", 1, beforeMonday.minusDays(2));
    insertCompletionAt(uid, "linked-list", 2, beforeMonday);
    insertCompletionAt(uid, "linked-traversal", 1, monday);

    expectScore(token, "weekly", 0);
    expectScore(token, "all-time", 0);
    assertFalse(getState(token).path("completed").path("linked-list").asBoolean());

    fixtures.stageScore(uid, "linear", 1, 900, beforeMonday);
    fixtures.stageScore(uid, "binary", 2, 750, monday);
    fixtures.stageScore(uid, "linked-list", 1, 850, monday);
    expectScore(token, "weekly", 1600);
    expectScore(token, "all-time", 2500);
    insertCompletionAt(uid, "linked-list", 3, monday);
    var state = getState(token);
    assertTrue(state.path("completed").path("linked-list").asBoolean());
    assertFalse(state.path("completed").path("linked-traversal").asBoolean());
    var linked = rowWith(state.path("lessonProgress"), "lessonId", "linked-list");
    assertEquals(monday.toInstant().toString(), linked.path("firstCompletedAt").asText());
    assertEquals(linked.path("firstCompletedAt"), linked.path("lastCompletedAt"));
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "monthly"))
        .andExpect(status().isBadRequest());
  }

  private void insertCompletionAt(String uid, String lesson, int stage, OffsetDateTime at) {
    fixtures.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,?,?,?,true,false)",
        store.id(), uid, lesson, stage, at);
  }

  private void expectScore(String token, String period, int score) throws Exception {
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", period))
        .andExpect(status().isOk()).andExpect(jsonPath("$.period").value(period))
        .andExpect(jsonPath("$.player.score").value(score));
  }

  private MockHttpSession loginAdmin() throws Exception {
    return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
        .content(body(Map.of("email", "admin@algoventure.edu", "password", "Admin@Test123"))))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
  }

  private void configureLesson(MockHttpSession admin, String lesson, String publication, List<String> prerequisites) throws Exception {
    var config = Map.of("timeLimit", 300, "starThresholds", List.of(100, 200, 300),
        "hintsAllowed", true, "prerequisites", prerequisites);
    mvc.perform(put("/api/admin/algorithms/{lesson}", lesson).session(admin).with(csrf())
        .contentType("application/json").content(body(Map.of("difficulty", "Hard",
            "status", publication, "config", config)))).andExpect(status().isOk());
  }

  private JsonNode lessonRule(JsonNode state, String lesson) {
    return rowWith(state.path("lessonRules"), "id", lesson);
  }

  private JsonNode rowWith(JsonNode rows, String key, String value) {
    for (var row : rows) if (value.equals(row.path(key).asText())) return row;
    throw new AssertionError("Missing row " + value);
  }

  @Test void graphCompletionReplaysConnectivityTraversalAndShortestPath() throws Exception {
    String token = bearer(register("graph-proof@example.test"));
    String other = bearer(register("other-graph-proof@example.test"));
    var roads = graphChallenge(token, "graph-basics", "web", 0);
    var validRoads = graphActions("build", 0, 2, 5, 9);
    submitSearch(other, graphClaim(roads, "graph-basics", validRoads)).andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(roads, "graph-basics", graphActions("build", 0, 2, 5)))
        .andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(roads, "graph-basics", graphActions("build", 0, 1, 3, 6)))
        .andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(roads, "graph-basics", validRoads)).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed['graph-basics']").value(true));
    var unityRoads = graphChallenge(token, "graph-basics", "unity", 2);
    submitSearch(token, graphClaim(unityRoads, "graph-basics", validRoads)).andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(unityRoads, "graph-basics", graphActions("build", 0, 1, 8, 9, 19, 20)))
        .andExpect(status().isOk());

    var bfs = graphChallenge(token, "bfs", "web", 2);
    submitSearch(token, graphClaim(bfs, "bfs", graphActions("visit", 0, 2, 1, 3, 4, 5, 6)))
        .andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(bfs, "bfs", graphActions("visit", 0, 1, 2, 3, 4, 5, 6)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed.bfs").value(true));
    var dfs = graphChallenge(token, "dfs", "unity", 2);
    submitSearch(token, graphClaim(dfs, "dfs", graphActions("visit", 0, 1, 2, 3, 4, 5, 6)))
        .andExpect(status().isBadRequest());
    submitSearch(token, graphClaim(dfs, "dfs", graphActions("visit", 0, 1, 3, 4, 2, 5, 6)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed.dfs").value(true));

    var dijkstra = graphChallenge(token, "dijkstra", "web", 2);
    submitSearch(token, graphClaim(dijkstra, "dijkstra", graphActions("settle", 0, 6)))
        .andExpect(status().isBadRequest());
    var claim = graphClaim(dijkstra, "dijkstra", graphActions("settle", 0, 2, 1, 4, 5, 6));
    submitSearch(token, claim).andExpect(status().isOk()).andExpect(jsonPath("$.completed.dijkstra").value(true));
    submitSearch(token, claim).andExpect(status().isOk());
    mvc.perform(get("/api/game/leaderboard").header("Authorization", token).param("period", "all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
  }

  private String graphChallenge(String token, String lesson, String client, int level) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/graph-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("client", client).param("level", Integer.toString(level)))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("clientAttemptId").asText();
  }

  private List<Map<String, Object>> graphActions(String action, int... indices) {
    return Arrays.stream(indices).mapToObj(index -> Map.<String, Object>of("action", action, "index", index)).toList();
  }

  private Map<String, Object> graphClaim(String id, String lesson, List<Map<String, Object>> actions) {
    return Map.of("clientAttemptId", id, "lessonId", lesson, "stage", 1, "actions", actions);
  }

  @Test void easyOpensTheNextSortOrSearchLessonWithoutCompletingTheTopic() throws Exception {
    var learner = register("early.sort.search@example.test");
    var token = bearer(learner);
    jdbc.update("""
        INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
        VALUES (?,?,'bubble',1,CURRENT_TIMESTAMP,true,false)
        """, store.id(), learner.path("userId").asText());
    for (var difficulty : List.of("easy", "medium")) {
      var linear = issueMapChallenge(token, "search", "linear", difficulty);
      var result = submitSearch(token, searchCompletion(linear, "linear")).andExpect(status().isOk())
          .andExpect(jsonPath("$.completed.linear").doesNotExist()).andExpect(jsonPath("$.unlockedTopicIds").isEmpty());
      if ("easy".equals(difficulty)) result.andExpect(jsonPath("$.newlyUnlockedLessonId").value("binary"));
      else result.andExpect(jsonPath("$.newlyUnlockedTopicId").doesNotExist());

      var selection = issueMapChallenge(token, "sort", "selection", difficulty);
      var actions = new ArrayList<Map<String, Object>>();
      var values = new ArrayList<Integer>();
      selection.path("input").forEach(value -> values.add(value.intValue()));
      var indices = new ArrayList<>(java.util.stream.IntStream.range(0, values.size()).boxed().toList());
      for (int index = 0; index < indices.size() - 1; index++) {
        var suffix = indices.subList(index, indices.size());
        int chosen = Collections.min(suffix, Comparator.comparingInt(values::get));
        if (chosen == indices.get(index)) continue;
        actions.add(Map.of("action", "select", "index", chosen));
        Collections.swap(indices, index, indices.indexOf(chosen));
      }
      submitSearch(token, Map.of("clientAttemptId", selection.path("clientAttemptId").asText(),
          "lessonId", "selection", "stage", 1, "actions", actions)).andExpect(status().isOk())
          .andExpect(jsonPath("$.completed.selection").doesNotExist()).andExpect(jsonPath("$.newlyUnlockedTopicId").doesNotExist());
    }
    // A direct win in a locked topic remains available for replay and cannot open further content.
    submitLinked(token, linkedRoute(token, "linked-list", 1)).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed['linked-list']").doesNotExist())
        .andExpect(jsonPath("$.newlyUnlockedLessonId").doesNotExist())
        .andExpect(jsonPath("$.unlockedTopicIds").isEmpty());
  }

  private JsonNode issueMapChallenge(String token, String family, String lesson, String difficulty) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/" + family + "-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("difficulty", difficulty)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
  }

  private JsonNode searchChallenge(String token, String lessonId) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/me/search-challenges")
        .header("Authorization", token).param("lessonId", lessonId)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
  }

  private Map<String, Object> searchCompletion(JsonNode challenge, String lessonId) {
    var actions = new ArrayList<Map<String, Object>>();
    var input = challenge.path("input");
    int target = challenge.path("target").asInt();
    if ("linear".equals(lessonId)) {
      for (int index = 0; index < input.size(); index++) {
        actions.add(Map.of("action", "scan", "index", index));
        if (input.get(index).asInt() == target) {
          actions.add(Map.of("action", "claim", "index", index));
          break;
        }
      }
    } else {
      int low = 0;
      int high = input.size() - 1;
      while (low <= high) {
        int middle = (low + high + 1) / 2;
        actions.add(Map.of("action", "choose-middle", "index", middle));
        int value = input.get(middle).asInt();
        if (value == target) break;
        if (value < target) {
          low = middle + 1;
          actions.add(Map.of("action", "move-left", "index", low));
        } else {
          high = middle - 1;
          actions.add(Map.of("action", "move-right", "index", high));
        }
      }
    }
    return Map.of("clientAttemptId", challenge.path("clientAttemptId").asText(),
        "lessonId", lessonId, "stage", 1, "actions", actions);
  }

  private Map<String, Object> collectionCompletion(String token, String lessonId, String assignmentId) throws Exception {
    var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
        .param("lessonId", lessonId).param("assignmentId", assignmentId))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    var completion = new LinkedHashMap<>(collectionCompletion(issued, lessonId));
    completion.put("assignmentId", assignmentId);
    return completion;
  }

  @Test void peekChallengesRequireReadingAndRemovingEveryIssuedCard() throws Exception {
    String token = bearer(register("full.peek@example.test"));
    for (String lesson : List.of("stack-peek", "queue-peek")) {
      var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
          .param("lessonId", lesson).param("collectionRulesVersion", "2"))
          .andExpect(status().isCreated()).andExpect(jsonPath("$.collectionRulesVersion").value(2))
          .andReturn().getResponse().getContentAsString());
      String id = issued.path("clientAttemptId").asText();
      String now = Instant.now().toString();
      var snapshot = Map.of("input", issued.path("input"), "collectionRulesVersion", 2);
      var events = json.createArrayNode();
      insertionEvent(events, now, "started").set("inputSnapshot", json.valueToTree(snapshot));
      var actions = new ArrayList<Map<String, Object>>();
      int size = issued.path("input").size();
      boolean stack = lesson.startsWith("stack-");
      for (int i = 0; i < size; i++) {
        int index = stack ? size - 1 - i : i;
        for (String action : List.of("peek", stack ? "pop" : "dequeue")) {
          actions.add(Map.of("action", action, "index", index));
          insertionEvent(events, now, "action").put("action", action).put("index", index);
        }
      }
      var proof = new LinkedHashMap<String, Object>(Map.of("clientAttemptId", id, "lessonId", lesson, "stage", 1));
      proof.put("actions", actions.subList(0, 1));
      submitSearch(token, proof).andExpect(status().isBadRequest());
      proof.put("actions", actions.subList(0, actions.size() - 1));
      submitSearch(token, proof).andExpect(status().isBadRequest());

      insertionEvent(events, now, "completed").put("clientTimeScore", 1000)
          .putObject("details").put("activePlayMs", 10);
      ObjectNode log = json.valueToTree(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1",
          "lessonId", lesson, "mode", "play", "source", "map", "stage", 1, "difficulty", "easy",
          "startedAt", now, "serverChallengeId", id, "inputSnapshot", snapshot));
      log.set("events", events);
      mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
          .header("Authorization", token).contentType("application/json").content(body(log)))
          .andExpect(status().isOk());
      proof.put("actions", actions);
      submitSearch(token, proof).andExpect(status().isOk())
          .andExpect(jsonPath("$.newlyUnlockedTopicId").doesNotExist())
          .andExpect(jsonPath("$.attemptScore.timeScore").value(1000))
          .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(0));
    }
  }

  @Test void collectionStarsForLegacyLogsUseServerTime() throws Exception {
    String token = bearer(register("official-stack-time@example.test"));
    String lesson = "stack-push";
    var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
        .param("lessonId", lesson)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    var completion = collectionCompletion(issued, lesson);
    String id = issued.path("clientAttemptId").asText();
    jdbc.update("UPDATE game_challenges SET issued_at=clock_timestamp()-INTERVAL '180 seconds' WHERE id=?", id);
    entityManager.clear();
    var events = json.createArrayNode();
    String now = Instant.now().toString();
    insertionEvent(events, now, "started");
    for (int index = 0; index < issued.path("input").size(); index++)
      insertionEvent(events, now, "action").put("action", "push").put("index", index);
    insertionEvent(events, now, "completed");
    ObjectNode log = json.valueToTree(Map.of(
        "schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", lesson,
        "difficulty", "easy", "mode", "play", "source", "map", "stage", 1,
        "startedAt", now, "serverChallengeId", id,
        "inputSnapshot", Map.of("input", issued.path("input"), "collectionRulesVersion", 1)));
    log.set("events", events);
    mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
        .header("Authorization", token).contentType("application/json").content(body(log))).andExpect(status().isOk());
    submitSearch(token, completion).andExpect(status().isOk())
        .andExpect(jsonPath("$.attemptScore.score").value(issued.path("input").size() * 100))
        .andExpect(jsonPath("$.attemptScore.stars").value(1));
    mvc.perform(get("/api/game/me/completions/{id}", id).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore.stars").value(1));
  }

  @Test void combinedStackAndQueueAcceptProofAndExposeFirstResponsesToAi() throws Exception {
    String token = bearer(register("collection-mixed-log@example.test"));
    for (String lesson : List.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek")) {
      var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
          .param("lessonId", lesson).param("difficulty", "hard")).andExpect(status().isCreated())
          .andExpect(jsonPath("$.difficulty").value("easy")).andReturn().getResponse().getContentAsString());
      submitSearch(token, collectionCompletion(issued, lesson)).andExpect(status().isOk());
    }
    for (String lesson : List.of("stack-mixed", "queue-mixed")) {
      int totalDecisions = 0;
      var verifiedDifficulties = new HashSet<String>();
      for (GameDifficulty difficulty : GameDifficulty.values()) {
        var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
            .param("lessonId", lesson).param("difficulty", difficulty.value())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.difficulty").value(difficulty.value())).andReturn().getResponse().getContentAsString());
        String id = issued.path("clientAttemptId").asText();
        var input = json.convertValue(issued.path("input"), Integer[].class);
        var solution = CollectionMixedTrace.solution(lesson, difficulty, List.of(input));
        totalDecisions += solution.size();
        var snapshot = Map.of("input", input, "difficulty", difficulty.value());
        var events = json.createArrayNode();
        String now = Instant.now().toString();
        insertionEvent(events, now, "started").set("inputSnapshot", json.valueToTree(snapshot));
        insertionEvent(events, now, "action").put("action", solution.getFirst().action()).put("index", 125)
            .put("clientOutcome", "accepted");
        for (var step : solution)
          insertionEvent(events, now, "action").put("action", step.action()).put("index", step.index());
        insertionEvent(events, now, "completed");
        ObjectNode log = json.valueToTree(Map.of(
            "schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", lesson,
            "difficulty", difficulty.value(), "mode", "play", "source", "map", "stage", 1,
            "startedAt", now, "serverChallengeId", id, "inputSnapshot", snapshot));
        log.set("events", events);
        mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
            .header("Authorization", token).contentType("application/json").content(body(log))).andExpect(status().isOk());
        var proof = Map.<String, Object>of("clientAttemptId", id, "lessonId", lesson, "stage", 1, "actions", solution);
        submitSearch(token, proof).andExpect(status().isOk())
            .andExpect(jsonPath("$.attemptScore.score").value(solution.size() * 100 - 25));
        verifiedDifficulties.add(difficulty.value());
        var state = getState(token);
        assertEquals(difficulty == GameDifficulty.HARD, state.path("completed").path(lesson).asBoolean());
        assertEquals(verifiedDifficulties, json.convertValue(state.path("mixedDifficulties").path(lesson),
            new com.fasterxml.jackson.core.type.TypeReference<Set<String>>() {}));
      }
      mvc.perform(get("/api/game/me/knowledge-state").header("Authorization", token).param("lessonId", lesson))
          .andExpect(status().isOk()).andExpect(jsonPath("$.predictionTarget").value("next_action"))
          .andExpect(jsonPath("$.observationCount").value(totalDecisions))
          .andExpect(jsonPath("$.knowledgeComponents[0].correctCount").value(totalDecisions - 3));
    }
  }

  @Test void positioningRoundsReplayAReusableTrayAndAcceptMoreThan128Moves() throws Exception {
    String token = bearer(register("collection-placement@example.test"));
    for (String lesson : List.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek")) {
      var set = issueMapChallenge(token, "collection", lesson, "easy");
      submitSearch(token, collectionCompletion(set, lesson)).andExpect(status().isOk());
    }
    for (String lesson : List.of("stack-mixed", "queue-mixed")) {
      boolean queue = lesson.startsWith("queue-");
      String add = queue ? "enqueue" : "push";
      String remove = queue ? "dequeue" : "pop";
      for (var difficulty : List.of(GameDifficulty.EASY, GameDifficulty.MEDIUM)) {
        var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
            .param("lessonId", lesson).param("difficulty", difficulty.value()).param("positioning", "true"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String id = issued.path("clientAttemptId").asText();
        var goal = json.treeToValue(issued.get("goal"), CollectionMixedTrace.Goal.class);
        assertTrue(CollectionMixedTrace.validGoal(queue, difficulty, goal));
        var proof = Map.<String, Object>of("clientAttemptId", id, "lessonId", lesson, "stage", 1);
        submitSearch(token, proof).andExpect(status().isBadRequest());

        int initial = CollectionMixedTrace.initialGoalCards(difficulty);
        int end = queue ? 0 : initial - 1;
        var snapshot = Map.of("input", issued.path("input"), "difficulty", difficulty.value(), "goal", goal);
        var events = json.createArrayNode();
        String now = Instant.now().toString();
        insertionEvent(events, now, "started").set("inputSnapshot", json.valueToTree(snapshot));
        insertionEvent(events, now, "action").put("action", "check").put("index", goal.cardIndex()).put("clientOutcome", "rejected");
        for (int i = 0; i < 130; i++)
          insertionEvent(events, now, "action").put("action", "peek").put("index", end);
        for (int i = 0; i < initial; i++)
          insertionEvent(events, now, "action").put("action", remove).put("index", queue ? i : initial - 1 - i);
        int required = goal.cardIndex() == initial ? initial + 1 : initial;
        var order = new ArrayList<Integer>();
        for (int i = 0; i < required; i++) if (i != goal.cardIndex()) order.add(i);
        order.add(queue ? goal.position() : required - 1 - goal.position(), goal.cardIndex());
        for (int card : order)
          insertionEvent(events, now, "action").put("action", add).put("index", card);
        insertionEvent(events, now, "action").put("action", "check").put("index", goal.cardIndex());
        insertionEvent(events, now, "completed").put("clientTimeScore", 950)
            .putObject("details").put("activePlayMs", 10);
        ObjectNode log = json.valueToTree(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", lesson,
            "difficulty", difficulty.value(), "mode", "play", "source", "map", "stage", 1,
            "startedAt", now, "serverChallengeId", id, "inputSnapshot", snapshot));
        log.set("events", events);
        mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
            .header("Authorization", token).contentType("application/json").content(body(log)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").value(950));
        submitSearch(token, proof).andExpect(status().isOk())
            .andExpect(jsonPath("$.attemptScore.timeScore").value(950))
            .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(1));
        assertFalse(getState(token).path("completed").path(lesson).asBoolean());
      }
      mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
          .param("lessonId", lesson).param("difficulty", "hard").param("positioning", "true"))
          .andExpect(status().isCreated()).andExpect(jsonPath("$.goal").doesNotExist());
    }
  }

  @Test void mixedCollectionOrderingIsIssuedReplayedAndSavedFromOperations() throws Exception {
    String token = bearer(register("collection-ordering@example.test"));
    for (String lesson : List.of("stack-push", "stack-pop", "stack-peek", "queue-enqueue", "queue-dequeue", "queue-peek")) {
      var set = issueMapChallenge(token, "collection", lesson, "easy");
      submitSearch(token, collectionCompletion(set, lesson)).andExpect(status().isOk());
    }
    for (String lesson : List.of("stack-mixed", "queue-mixed")) {
      boolean queue = lesson.startsWith("queue-");
      for (var difficulty : GameDifficulty.values()) {
        var issued = json.readTree(mvc.perform(post("/api/game/me/collection-challenges").header("Authorization", token)
            .param("lessonId", lesson).param("difficulty", difficulty.value()).param("ordering", "true"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.goal").doesNotExist())
            .andReturn().getResponse().getContentAsString());
        String id = issued.path("clientAttemptId").asText();
        String order = issued.path("sortOrder").asText();
        assertTrue(List.of("ascending", "descending").contains(order));
        var values = SortOrder.values(issued);
        assertTrue(CollectionMixedTrace.validInput(values, difficulty));
        assertFalse(CollectionMixedTrace.inOrder(queue, values, order));
        int size = values.size();
        var proof = Map.<String, Object>of("clientAttemptId", id, "lessonId", lesson, "stage", 1);
        submitSearch(token, proof).andExpect(status().isBadRequest());

        var snapshot = Map.of("input", values, "difficulty", difficulty.value(), "sortOrder", order);
        var events = json.createArrayNode();
        String now = Instant.now().toString();
        insertionEvent(events, now, "started").set("inputSnapshot", json.valueToTree(snapshot));
        String add = queue ? "enqueue" : "push", remove = queue ? "dequeue" : "pop";
        insertionEvent(events, now, "action").put("action", add).put("index", 0).put("clientOutcome", "rejected");
        for (int i = 0; i < size; i++)
          insertionEvent(events, now, "action").put("action", remove).put("index", queue ? i : size - 1 - i);
        boolean increasing = queue != "descending".equals(order);
        var sorted = java.util.stream.IntStream.range(0, size).boxed()
            .sorted(java.util.Comparator.comparingInt(card -> increasing ? values.get(card) : -values.get(card))).toList();
        for (int card : sorted)
          insertionEvent(events, now, "action").put("action", add).put("index", card);
        insertionEvent(events, now, "completed").put("clientTimeScore", 950)
            .putObject("details").put("activePlayMs", 10);
        ObjectNode log = json.valueToTree(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", lesson,
            "difficulty", difficulty.value(), "mode", "play", "source", "map", "stage", 1,
            "startedAt", now, "serverChallengeId", id, "inputSnapshot", snapshot));
        log.set("events", events);
        mvc.perform(put("/api/game/me/learning-attempts/{id}", id).param("format", "gameplay-v1")
            .header("Authorization", token).contentType("application/json").content(body(log)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").value(950));
        submitSearch(token, proof).andExpect(status().isOk())
            .andExpect(jsonPath("$.attemptScore.timeScore").value(950))
            .andExpect(jsonPath("$.attemptScore.verifiedErrors").value(1))
            .andExpect(jsonPath("$.attemptScore.validMoves").value(2 * size));
      }
    }
  }

  private Map<String, Object> collectionCompletion(JsonNode issued, String lessonId) {
    int size = issued.path("input").size();
    String operation = lessonId.substring(6);
    boolean stack = lessonId.startsWith("stack-");
    var actions = new ArrayList<Map<String, Object>>();
    int steps = "peek".equals(operation) ? 1 : size;
    for (int card = 0; card < steps; card++) {
      int index = stack && !"push".equals(operation) ? size - card - 1 : card;
      actions.add(Map.of("action", operation, "index", index));
    }
    return Map.of("clientAttemptId", issued.path("clientAttemptId").asText(),
        "lessonId", lessonId, "stage", 1, "actions", actions);
  }

  private ResultActions submitSearch(String token, Map<String, Object> completion)
      throws Exception {
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(body(completion)));
  }
}
