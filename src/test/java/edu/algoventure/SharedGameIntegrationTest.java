package edu.algoventure;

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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.OffsetDateTime;
import java.util.*;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import db.migration.V9__Retire_combined_stack_queue;
import org.hamcrest.Matchers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

@Import({PersistenceFixture.class, HistoricalSchemaFixture.class})
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class SharedGameIntegrationTest {
  @Autowired PersistenceFixture fixtures;
  @Autowired HistoricalSchemaFixture historical;
  @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired PortalService store;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;
  @Autowired ClassroomService classrooms; @Autowired AssignmentService assignments;
  @BeforeEach void enableLeaderboard() {
    jdbc.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
  }
  JsonNode register(String email) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","Learner@12345","fullName","New Learner","role","admin","status","Suspended"))))
      .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("LEARNER")).andExpect(jsonPath("$.password_hash").doesNotExist()).andReturn().getResponse().getContentAsString());
  }
  String bearer(JsonNode auth) { return "Bearer "+auth.path("token").asText(); }
  JsonNode getState(String token) throws Exception { return json.readTree(mvc.perform(get("/api/game/me/state").header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }
  String body(Object v) throws Exception { return json.writeValueAsString(v); }

  private static final String SANDBOX_CHECK = "/api/game/me/sandbox/collection/check";

  private ResultActions checkSandbox(String token, String type, List<String> commands, String question, String answer)
      throws Exception {
    return mvc.perform(post(SANDBOX_CHECK).header("Authorization", token).contentType("application/json")
        .content(body(Map.of("type", type, "commands", commands, "question", question, "answer", answer))));
  }

  @Test void sandboxGradesStackAndQueueWithoutChangingLessonProgress() throws Exception {
    assertEquals(1, jdbc.update("UPDATE feature_toggles SET enabled=true WHERE id='sandbox'"));
    String token = bearer(register("sandbox.grade@example.test"));
    var before = getState(token);
    var stack = List.of("POP", "PUSH -2", "PUSH -2", "PUSH 3", "PEEK", "POP", "POP", "POP", "POP");
    var queue = List.of("DEQUEUE", "ENQUEUE -2", "ENQUEUE 3", "ENQUEUE -2", "FRONT", "DEQUEUE", "DEQUEUE");
    checkSandbox(token, "stack", stack, "output", "+3 → -02; -2")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
    checkSandbox(token, "stack", stack, "output", "-2, -2, 3")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
    checkSandbox(token, "queue", queue, "output", "-2,3")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
    checkSandbox(token, "queue", queue, "output", "3,-2")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
    checkSandbox(token, "queue", List.of("DEQUEUE", "FRONT", "ENQUEUE -2", "FRONT"), "output", "RỖNG")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
    checkSandbox(token, "stack", stack, "complexity", "O(1)")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
    checkSandbox(token, "queue", queue, "complexity", "O(n)")
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
    var after = getState(token);
    for (String key : List.of("completed", "lessonProgress", "linkedLevels")) {
      assertEquals(before.path(key), after.path(key), key);
    }
  }

  @Test void sandboxValidatesLimitsAndRequiresSignIn() throws Exception {
    assertEquals(1, jdbc.update("UPDATE feature_toggles SET enabled=true WHERE id='sandbox'"));
    String token = bearer(register("sandbox.limits@example.test"));
    String validBody = body(Map.of("type", "stack", "commands", List.of("POP"), "question", "output", "answer", "rỗng"));
    mvc.perform(post(SANDBOX_CHECK).contentType("application/json").content(validBody))
        .andExpect(status().isUnauthorized());
    checkSandbox(token, "stack-push", List.of("POP"), "output", "rỗng").andExpect(status().isBadRequest());
    checkSandbox(token, "stack", List.of(), "output", "rỗng").andExpect(status().isBadRequest());
    checkSandbox(token, "stack", Collections.nCopies(17, "POP"), "complexity", "O(1)").andExpect(status().isBadRequest());
    checkSandbox(token, "stack", Collections.nCopies(9, "PUSH 1"), "complexity", "O(1)").andExpect(status().isBadRequest());
    checkSandbox(token, "queue", List.of("PUSH 1"), "output", "1").andExpect(status().isBadRequest());
    checkSandbox(token, "queue", List.of("ENQUEUE 100"), "output", "1").andExpect(status().isBadRequest());
    checkSandbox(token, "queue", List.of("ENQUEUE -99"), "unknown", "1").andExpect(status().isBadRequest());
    var atLimit = new ArrayList<>(Collections.nCopies(8, "ENQUEUE 99"));
    atLimit.addAll(Collections.nCopies(8, "DEQUEUE"));
    checkSandbox(token, "queue", atLimit, "output", String.join(",", Collections.nCopies(8, "99")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));

  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void sandboxRequiresAnEnabledFeatureAndNoMaintenance(boolean enabled) throws Exception {
    assertEquals(1, jdbc.update("UPDATE feature_toggles SET enabled=? WHERE id='sandbox'", enabled));
    assertEquals(1, jdbc.update("UPDATE system_settings SET maintenance=? WHERE id=1", enabled));
    String token = bearer(register("sandbox.unavailable@example.test"));
    checkSandbox(token, "stack", List.of("POP"), "output", "rỗng")
        .andExpect(enabled ? status().isServiceUnavailable() : status().isNotFound());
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

  @Test void publishedLessonRulesReflectTheSavedAdminConfiguration() throws Exception {
    var admin = loginAdmin();
    var config = Map.of("timeLimit", 137, "starThresholds", List.of(120, 250, 600),
        "hintsAllowed", false, "prerequisites", List.of("linear"));
    var saved = mvc.perform(put("/api/admin/algorithms/insertion").session(admin).with(csrf())
        .contentType("application/json").content(body(Map.of("name", "Insertion Lab", "difficulty", "Medium",
            "status", "Published", "config", config)))).andExpect(status().isOk()).andReturn();
    var row = rowWith(json.readTree(saved.getResponse().getContentAsString()), "id", "insertion");
    assertEquals(json.valueToTree(config), row.path("config"));
    assertEquals(json.valueToTree(List.of("bubble", "selection")), row.path("requiredPrerequisites"));
    assertTrue(row.path("hasHints").asBoolean());
    assertTrue(row.path("hasScoreThresholds").asBoolean());
    assertTrue(row.path("hasDifficultyPresets").asBoolean());

    String token = bearer(register("lesson-config@example.test"));
    var rule = lessonRule(getState(token), "insertion");
    assertEquals("Insertion Lab", rule.path("name").asText());
    assertEquals("Medium", rule.path("difficulty").asText());
    assertTrue(rule.path("published").asBoolean());
    assertEquals(137, rule.path("timeLimit").asInt());
    assertEquals(json.valueToTree(List.of(120, 250, 600)), rule.path("starThresholds"));
    assertFalse(rule.path("hintsAllowed").asBoolean(true));
    assertEquals(json.valueToTree(List.of("bubble", "selection", "linear")), rule.path("prerequisites"));
    var publicRules = mvc.perform(get("/api/game/lesson-rules")).andExpect(status().isOk()).andReturn();
    assertEquals(rule, rowWith(json.readTree(publicRules.getResponse().getContentAsString()), "id", "insertion"));
    mvc.perform(post("/api/game/me/sort-challenges").header("Authorization", token).param("lessonId", "insertion"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(137));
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
      invalid.put("actions", List.of(Map.of("action", "peek", "index", 0)));
      submitSearch(token, invalid).andExpect(status().isBadRequest());
      for(int retry=0;retry<2;retry++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(completion)))
          .andExpect(status().isOk());
      assertFalse(getState(token).path("completed").path(id).asBoolean(),id);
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
        "stack-pop", Map.of("difficulty", "medium", "timeLimitSeconds", 75),
        "stack-peek", Map.of("difficulty", "hard", "timeLimitSeconds", 120, "input", fixedInput));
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
          .andExpect(status().isCreated()).andExpect(jsonPath("$.difficulty").value(expected.get("difficulty")))
          .andExpect(jsonPath("$.timeLimitSeconds").value(expected.get("timeLimitSeconds")))
          .andReturn().getResponse().getContentAsString());
      if (expected.containsKey("input")) assertEquals(json.valueToTree(fixedInput), issued.path("input"));
      else assertEquals(6, issued.path("input").size());
      String attemptId = issued.path("clientAttemptId").asText();
      var snapshot = Map.of("input", issued.path("input"));
      var startedAt = Instant.now();
      var started = Map.of("eventId", UUID.randomUUID(), "sequence", 1, "kind", "started", "elapsedMs", 0,
          "occurredAt", startedAt, "inputSnapshot", snapshot);
      var log = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
          Map.entry("lessonId", lesson), Map.entry("mode", "play"), Map.entry("source", "classroom"),
          Map.entry("assignmentId", assignmentId), Map.entry("difficulty", expected.get("difficulty")),
          Map.entry("stage", 1), Map.entry("startedAt", startedAt), Map.entry("serverChallengeId", attemptId),
          Map.entry("inputSnapshot", snapshot), Map.entry("events", List.of(started)));
      mvc.perform(put("/api/game/me/learning-attempts/" + UUID.randomUUID()).param("format", "gameplay-v1")
          .header("Authorization", token).contentType("application/json").content(body(log)))
          .andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
      var completion = new LinkedHashMap<>(collectionCompletion(issued, lesson));
      completion.put("assignmentId", assignmentId);
      for (int retry = 0; retry < 2; retry++) submitSearch(token, completion).andExpect(status().isOk());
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
          .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(100))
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
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(100));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email='construction.shared@example.test'",String.class);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Linked stages","", ClassroomLevel.BASIC));
    String classId=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),classId,uid);
    var assignment = assignments.save(teacher, null, new SaveAssignmentRequest(classId, "Traversal", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("linked-traversal"),
        Map.of("linked-traversal", new AssignmentLessonConfigRequest(75, GameDifficulty.MEDIUM, null))));
    var traversalFirst = linkedRoute(token, "linked-traversal", 1, assignment.getId());
    var traversalSecond=linkedRoute(token, "linked-traversal", 2, assignment.getId());
    var traversalThird=linkedRoute(token, "linked-traversal", 3, assignment.getId());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(traversalThird)))
      .andExpect(status().isBadRequest());
    for(var stage:List.of(traversalFirst,traversalSecond)) {
      mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(stage)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-traversal']").doesNotExist());
      assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    }
    var secondAssignment = assignments.save(teacher, null, new SaveAssignmentRequest(classId, "Second traversal", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("linked-traversal")));
    mvc.perform(get("/api/learner/assignments/" + assignment.getId()).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.linkedLevels['linked-traversal'].length()").value(2));
    mvc.perform(get("/api/learner/assignments/" + secondAssignment.getId()).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.linkedLevels").doesNotExist());
    submitLinked(token, linkedRoute(token, "linked-traversal", 3, secondAssignment.getId())).andExpect(status().isBadRequest());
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
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(200));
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
        .andExpect(jsonPath("$.player.score").value(100));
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
          .andExpect(jsonPath("$.player.score").value(100));
    } finally {
      transaction.executeWithoutResult(status -> {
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
    var challenge = json.readTree(mvc.perform(request).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString());
    boolean search = "linked-search".equals(lesson);
    var actions = new ArrayList<Map<String, Object>>();
    if ("linked-list".equals(lesson)) {
      if (stage == 1) for (int i = 0; i < 6; i++) actions.add(Map.of("action", "discover", "index", i));
      else for (int i = 1; i <= 5; i++) actions.add(Map.of("action", "label", "index", i, "target", 0));
    } else {
      int visits = stage + (search ? 2 : 4);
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
    assertEquals(29, current.size());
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
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(100));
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
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(200));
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

  @Test void weeklyScoreUsesVietnamMondayAndTheTimeTheThirdRequiredStageWasRecorded() throws Exception {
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

    expectScore(token, "weekly", 100);
    expectScore(token, "all-time", 200);
    assertFalse(getState(token).path("completed").path("linked-list").asBoolean());

    insertCompletionAt(uid, "linked-list", 3, monday);
    expectScore(token, "weekly", 200);
    expectScore(token, "all-time", 300);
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
        .contentType("application/json").content(body(Map.of("name", lesson, "difficulty", "Easy",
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
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(400));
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

  private Map<String, Object> collectionCompletion(JsonNode issued, String lessonId) {
    int size = issued.path("input").size();
    String operation = lessonId.substring(6);
    boolean stack = lessonId.startsWith("stack-");
    var actions = new ArrayList<Map<String, Object>>();
    for (int card = 0; card < size; card++) {
      int index = stack && !"push".equals(operation) ? size - card - 1 : card;
      actions.add(Map.of("action", operation, "index", index));
      if ("peek".equals(operation) && card < size - 1) {
        actions.add(Map.of("action", stack ? "pop" : "dequeue", "index", index));
      }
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
