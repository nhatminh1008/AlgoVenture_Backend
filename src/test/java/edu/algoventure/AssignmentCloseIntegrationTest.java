package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AssignmentCloseIntegrationTest {
  private static final String LESSON = "graph-basics";
  private static final String DEVICE = "integration-learner-device";
  private static final String COMPLETIONS = "/api/game/me/completions";
  private static final List<Map<String, Object>> ROADS = List.of(0, 2, 5, 9).stream()
      .map(index -> Map.<String, Object>of("action", "build", "index", index)).toList();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;
  @Autowired edu.algoventure.service.ClassroomGames classroomGames;

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void deadlineWaitsForRegisteredGameWriteBeforePublishingAndFreezingTheScore(boolean valid) throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      String id = data.challenge("Active");
      var proof = scoredProof(data, id, 900);
      if (!valid) proof.put("actions", ROADS.subList(0, 1));
      String base = "/api/instructor/classes/" + data.cid;
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var request = pool.submit(() -> httpStatus(submit(data, proof)));
        try {
          waitForBlockedRequest(blocker, request);
          // Move the test cutoff just beyond the server arrival already observed above.
          pool.submit(() -> {
            jdbc.update("""
                update assignments set due=t::date,due_time=t::time from
                (select date_trunc('second',clock_timestamp() at time zone 'Asia/Ho_Chi_Minh')
                        +interval '1 second' t) d where id=?
                """, id);
            Thread.sleep(1050);
            classroomGames.expireDue();
            assertEquals(0, setNoticeCount(id));
            String game = "/api/instructor/assignments/" + id;
            mvc.perform(jsonPost(game + "/extend",Map.of("due", LocalDate.now().plusDays(8)))
                .session(data.teacher).with(csrf())).andExpect(status().isConflict());
            close(data, id).andExpect(status().isNoContent());
            assertEquals(0, setNoticeCount(id));
            var waiting = read(get(base+"/gradebook").session(data.teacher),200);
            assertFalse(waiting.get("canExport").asBoolean());
            assertTrue(waiting.get("blocker").asText().contains("đang xử lý"));
            mvc.perform(post(base+"/export").session(data.teacher).with(csrf())).andExpect(status().isConflict());
            mvc.perform(delete(game).session(data.teacher).with(csrf())).andExpect(status().isConflict());
            mvc.perform(delete(base).session(data.teacher).with(csrf())).andExpect(status().isConflict());
            assertEquals(0, count("classroom_exports","class_id",data.cid));
            return true;
          }).get(12, TimeUnit.SECONDS);
          return request;
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
      if (valid) assertEquals(200, pending.get(8, TimeUnit.SECONDS));
      else assertEquals(400, pending.get(8, TimeUnit.SECONDS));
      // A failed proof must not leave an orphaned pending write or suppress auto-submit.
      classroomGames.expireDue();
      classroomGames.expireDue();
      int mark = valid ? 90 : 0;
      assertEquals(valid ? 1 : 0, count("accepted_attempts", "assignment_id", id));
      assertEquals(1, setNoticeCount(id));
      assertTrue(jdbc.queryForObject("""
          select message from classroom_notices where work_id=? and kind='SET_COMPLETED'
          """, String.class, id).endsWith(" " + mark + "/100"));
      var settled = read(get(base+"/gradebook").session(data.teacher),200);
      assertTrue(settled.get("canExport").asBoolean());
      assertEquals(mark, settled.at("/students/0/results/0/score").asInt());
      assertEquals(mark, read(get("/api/learner/assignments/"+id).header("Authorization",data.token),200).get("score").asInt());
      mvc.perform(post(base+"/export").session(data.teacher).with(csrf())).andExpect(status().isNoContent());
      var bytes = mvc.perform(get(base+"/export").session(data.teacher)).andExpect(status().isOk())
          .andReturn().getResponse().getContentAsByteArray();
      assertTrue(new String(bytes, java.nio.charset.StandardCharsets.UTF_8).contains("\"Đã hoàn thành\",\"" + mark + "\""));
      assertArrayEquals(bytes, mvc.perform(get(base+"/export").session(data.teacher)).andExpect(status().isOk())
          .andReturn().getResponse().getContentAsByteArray());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"valid", "invalid", "competing"})
  void deviceChangeStopsPlayButKeepsEarlierUploadsAndNeverPublishesAPrematureZero(String scenario) throws Exception {
    boolean valid = !scenario.equals("invalid");
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      String work = data.challenge("Active");
      var timely = scoredProof(data, work, 900);
      var late = scoredProof(data, work, 950);
      if (!valid) timely.put("actions", ROADS.subList(0, 1));
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var request = pool.submit(() -> httpStatus(submit(data, timely)));
        try {
          waitForBlockedRequest(blocker, request);
          pool.submit(() -> {
            mvc.perform(get("/api/game/me/assignment-lesson-access").header("Authorization", data.token)
                .header("X-Classroom-Device", "B").header("X-Classroom-Playing", "true")
                .param("assignmentId", work).param("lessonId", LESSON)).andExpect(status().isConflict());
            classroomGames.expireDue(work);
            var waiting = gameGrade(data);
            assertEquals("DEVICE_CHANGED", waiting.path("reason").asText());
            assertFalse(waiting.get("canPlay").asBoolean());
            assertFalse(waiting.hasNonNull("score"));
            assertEquals(0, setNoticeCount(work));
            return true;
          }).get(8, TimeUnit.SECONDS);
          if (!scenario.equals("competing")) return List.of(request);
          // Another attempt on the first device arrives AFTER the switch but before
          // the first submission has been validated. It cannot improve the grade.
          var delayed = pool.submit(() -> httpStatus(submit(data, late)));
          waitForTwoGameUploads(work, data.uid, delayed);
          return List.of(request, delayed);
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
      assertEquals(valid ? 200 : 400, pending.getFirst().get(8, TimeUnit.SECONDS));
      if (pending.size() > 1) assertEquals(409, pending.getLast().get(8, TimeUnit.SECONDS));
      if (scenario.equals("valid")) {
        assertEquals(1, setNoticeCount(work));
        assertEquals(90, gameGrade(data).get("score").asInt());
      }
      classroomGames.expireDue();
      classroomGames.expireDue();
      if (valid) submit(data, timely).andExpect(status().isOk());
      submit(data, late).andExpect(status().isConflict());
      int mark = valid ? 90 : 0;
      assertEquals(valid ? 1 : 0, count("accepted_attempts", "assignment_id", work));
      assertEquals(1, setNoticeCount(work));
      assertTrue(jdbc.queryForObject("select message from classroom_notices where work_id=? and kind='SET_COMPLETED'",
          String.class, work).endsWith(" " + mark + "/100"));
      assertEquals(0, jdbc.queryForObject("select count(*) from classroom_rights where work_id=? and settle_device", Integer.class, work));
      var grade = gameGrade(data);
      assertEquals("DEVICE_CHANGED", grade.path("reason").asText());
      assertTrue(grade.get("completed").asBoolean());
      assertEquals(mark, grade.get("score").asInt());
      assertEquals(mark, read(get("/api/learner/assignments/"+work).header("Authorization",data.token),200).get("score").asInt());
      close(data, work).andExpect(status().isNoContent());
      String export = "/api/instructor/classes/" + data.cid + "/export";
      mvc.perform(post(export).session(data.teacher).with(csrf())).andExpect(status().isNoContent());
      var csv = mvc.perform(get(export).session(data.teacher)).andExpect(status().isOk()).andReturn().getResponse();
      assertTrue(csv.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"Đã hoàn thành\",\"" + mark + "\""));
    }
  }

  @Test void queuedDeviceWriteUsesItsArrivalAndLeavingSettlesTheNoticeBeforeRemovingEnrollment() throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      String work = data.challenge("Active");
      var onB = scoredProof(data, work, 900);
      var late = scoredProof(data, work, 950);
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var change = pool.submit(() -> httpStatus(mvc.perform(jsonPost(COMPLETIONS, onB)
            .header("Authorization", data.token).header("X-Classroom-Device", "B"))));
        try {
          waitForBlockedRequest(blocker, change);
          var request = pool.submit(() -> httpStatus(submit(data, late)));
          waitForTwoGameUploads(work, data.uid, request);
          return List.of(change, request);
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
      for (var response : pending) assertEquals(409, response.get(8, TimeUnit.SECONDS));
      assertEquals(0, count("accepted_attempts", "assignment_id", work));
      mvc.perform(delete("/api/learner/classes/" + data.cid).header("Authorization", data.token)
          .header("X-Classroom-Leave-Work", "none")).andExpect(status().isNoContent());
      assertEquals(1, setNoticeCount(work));
      assertTrue(jdbc.queryForObject("select message from classroom_notices where work_id=? and kind='SET_COMPLETED'",
          String.class, work).endsWith(" 0/100"));
      classroomGames.expireDue();
      assertEquals(1, setNoticeCount(work));
    }
  }

  private void waitForTwoGameUploads(String work, String uid, java.util.concurrent.Future<?> request) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    while (jdbc.queryForObject("""
        select count(*) from pg_locks where locktype='advisory' and granted and mode='ShareLock'
          and database=(select oid from pg_database where datname=current_database())
          and ((classid::bigint << 32) | objid::bigint)=hashtextextended(?,0)
        """, Integer.class, "av:game:" + work + ":" + uid) < 2) {
      if (request.isDone() || System.nanoTime() > until) fail("Expected both uploads to be in flight");
      Thread.sleep(20);
    }
  }

  private int setNoticeCount(String work) {
    return jdbc.queryForObject("select count(*) from classroom_notices where work_id=? and kind='SET_COMPLETED'",
        Integer.class, work);
  }

  @Test void templateTitleIsUniqueAfterTrimmingAndIgnoringCaseOnCreateAndRename() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    String path = "/api/instructor/assignment-templates";
    String title = "Đề thử " + UUID.randomUUID();
    var body = new HashMap<String, Object>(Map.of("title", "  " + title + "  ", "description", "", "algorithmIds", List.of(LESSON)));
    String firstId = read(jsonPost(path, body).session(teacher).with(csrf()), 201).path("id").asText();
    String secondId = null;
    try {
      body.put("title", "\u00a0" + title.toUpperCase(java.util.Locale.ROOT) + "\t");
      mvc.perform(jsonPost(path, body).session(teacher).with(csrf())).andExpect(status().isConflict())
          .andExpect(jsonPath("$.errors.title").isString());
      body.put("title", title + " B");
      secondId = read(jsonPost(path, body).session(teacher).with(csrf()), 201).path("id").asText();
      body.put("title", title.toUpperCase(java.util.Locale.ROOT));
      mvc.perform(put(path + "/" + secondId).session(teacher).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(body)))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.errors.title").isString());
      mvc.perform(put(path + "/" + firstId).session(teacher).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(body)))
          .andExpect(status().isOk()).andExpect(jsonPath("$.title").value(body.get("title")));
      mvc.perform(delete(path + "/" + firstId).session(teacher).with(csrf())).andExpect(status().isNoContent());
      mvc.perform(put(path + "/" + secondId).session(teacher).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().isOk());
    } finally {
      jdbc.update("DELETE FROM assignment_templates WHERE id=? OR id=?", firstId, secondId);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void concurrentDeliveriesReplayTheSameIntentAndAllowIndependentNewIntents(boolean sameIntent) throws Exception {
    String template = null;
    try (var data = scenario()) {
      template = read(jsonPost("/api/instructor/assignment-templates",
          Map.of("title", "Concurrent delivery " + data.cid, "description", "", "algorithmIds", List.of(LESSON)))
          .session(data.teacher).with(csrf()), 201).path("id").asText();
      String path = "/api/instructor/classes/" + data.cid + "/assignment-deliveries";
      var payload = Map.<String, Object>of("assignmentTemplateId", template, "recipientUserIds", List.of(data.uid),
          "due", LocalDate.now().plusDays(7), "deliveryRequestId", UUID.randomUUID());
      var otherPayload = new HashMap<>(payload);
      if (!sameIntent) otherPayload.put("deliveryRequestId", UUID.randomUUID());
      var callOrder = new AtomicInteger();
      var ready = new CountDownLatch(2);
      var pool = Executors.newFixedThreadPool(2);
      try {
        Callable<MockHttpServletResponse> deliver = () -> {
          var request = callOrder.getAndIncrement() == 0 ? payload : otherPayload;
          ready.countDown();
          if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Delivery start gate timed out");
          return mvc.perform(jsonPost(path, request).session(data.teacher).with(csrf())).andReturn().getResponse();
        };
        var first = pool.submit(deliver);
        var second = pool.submit(deliver);
        var results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        assertEquals(List.of(201, 201), results.stream().map(MockHttpServletResponse::getStatus).toList());
        var ids = new java.util.HashSet<String>();
        for (var response : results) {
          String assignmentId = json.readTree(response.getContentAsString()).path("id").asText();
          ids.add(assignmentId);
          assertEquals(1, count("assignment_recipients", "assignment_id", assignmentId));
        }
        assertEquals(sameIntent ? 1 : 2, ids.size());
        for (var request : List.of(payload, otherPayload)) {
          String stored = jdbc.queryForObject("SELECT id FROM assignments WHERE delivery_request_id=?",
              String.class, request.get("deliveryRequestId"));
          assertTrue(ids.contains(stored));
          assertEquals(stored, read(jsonPost(path, request).session(data.teacher).with(csrf()), 201).path("id").asText());
        }
        var changed = new HashMap<>(payload);
        changed.put("due", LocalDate.now().plusDays(8));
        mvc.perform(jsonPost(path, changed).session(data.teacher).with(csrf())).andExpect(status().isConflict());
        var newIntent = new HashMap<>(payload);
        newIntent.put("deliveryRequestId", UUID.randomUUID());
        String latest = read(jsonPost(path, newIntent).session(data.teacher).with(csrf()), 201).path("id").asText();
        assertTrue(ids.add(latest));
        assertEquals(ids.size(), count("assignments", "assignment_template_id", template));
        mvc.perform(delete("/api/instructor/classes/{id}", data.cid).session(data.teacher).with(csrf()))
            .andExpect(status().isConflict());
        for (String id : ids)
          mvc.perform(jsonPost("/api/instructor/assignments/" + id + "/cancel", Map.of("reason", "Incorrect data"))
              .session(data.teacher).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/instructor/classes/{id}", data.cid).session(data.teacher).with(csrf()))
            .andExpect(status().isNoContent());
        assertEquals(latest, read(jsonPost(path, newIntent).session(data.teacher).with(csrf()), 201)
            .path("id").asText());
        newIntent.put("deliveryRequestId", UUID.randomUUID());
        mvc.perform(jsonPost(path, newIntent).session(data.teacher).with(csrf()))
            .andExpect(status().isConflict());
      } finally {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
      }
    } finally {
      if (template != null) jdbc.update("DELETE FROM assignment_templates WHERE id=?", template);
    }
  }

  @Test void onlyOwningInstructorCanCloseAndDraftsStayEditable() throws Exception {
    try (var data = scenario()) {
      String active = data.challenge("Active");
      String draft = data.challenge("Draft");
      String quizDraft = data.quiz("Draft");
      var admin = login("admin@algoventure.edu", "Admin@Test123");
      String otherEmail = "other-instructor-" + UUID.randomUUID() + "@example.test";
      String otherId = read(jsonPost("/api/admin/users", Map.of("email", otherEmail, "name", "Other instructor",
          "password", "Instructor@Test123", "role", "instructor", "status", "Active"))
          .session(admin).with(csrf()), 201).path("id").asText();
      try {
        var other = login(otherEmail, "Instructor@Test123");
        mvc.perform(closeRequest(active).session(other)).andExpect(status().isNotFound());
        mvc.perform(closeRequest(active).session(admin)).andExpect(status().isForbidden());
        mvc.perform(closeRequest(active)).andExpect(status().isUnauthorized());
        mvc.perform(closeRequest(active).header("Authorization", data.token)).andExpect(status().isUnauthorized());
        close(data, UUID.randomUUID().toString()).andExpect(status().isNotFound());
        close(data, draft).andExpect(status().isNotFound());
        close(data, quizDraft).andExpect(status().isNotFound());
        mvc.perform(closeRequest(active).session(data.teacher).content("{\"reason\":\"  \"}"))
            .andExpect(status().isBadRequest());
        close(data, active).andExpect(status().isConflict());
        mvc.perform(delete("/api/instructor/assignments/{id}", active).session(data.teacher).with(csrf()))
            .andExpect(status().isConflict());
        submit(data, challenge(data, active)).andExpect(status().isOk());
        close(data, active).andExpect(status().isNoContent());
        close(data, active).andExpect(status().isNoContent());
        var state = read(get("/api/instructor/state").session(data.teacher), 200);
        assertEquals("Closed", item(state.path("assignments"), active).path("status").asText());
        assertEquals("Draft", item(state.path("assignments"), draft).path("status").asText());
        assertEquals("Draft", item(state.path("quizzes"), quizDraft).path("status").asText());
      } finally {
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", otherId);
        jdbc.update("DELETE FROM app_users WHERE id=?", otherId);
      }
    }
  }

  @Test void classroomLockPausesRecoveryAndCompletionWithoutConsumingAnotherAttempt() throws Exception {
    try (var data = scenario()) {
      var admin = login("admin@algoventure.edu", "Admin@Test123");
      String assignment = data.challenge("Active");
      String key = UUID.randomUUID().toString();
      var board = read(graphIssue(data, assignment).param("clientRequestId", key), 201);
      String attempt = board.path("clientAttemptId").asText();
      var proof = Map.<String, Object>of("clientAttemptId", attempt, "lessonId", LESSON, "stage", 1,
          "actions", ROADS, "assignmentId", assignment);

      setLock(admin, data.cid, true);
      mvc.perform(get("/api/game/me/assignment-lesson-access").header("Authorization", data.token)
          .header("X-Classroom-Device", DEVICE).header("X-Classroom-Playing", "true")
          .param("assignmentId", assignment).param("lessonId", LESSON))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      mvc.perform(graphIssue(data, assignment).param("clientRequestId", key))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      setLock(admin, data.cid, false);
      var retry = read(graphIssue(data, assignment).param("clientRequestId", key), 201);
      assertEquals(attempt, retry.path("clientAttemptId").asText());
      assertEquals(1, count("game_challenges", "assignment_id", assignment));

      setLock(admin, data.cid, true);
      submit(data, proof).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      setLock(admin, data.cid, false);
      submit(data, proof).andExpect(status().isOk());
      submit(data, proof).andExpect(status().isOk());
      assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?",
          Integer.class, data.uid, attempt));
      var next = read(graphIssue(data, assignment).param("clientRequestId", UUID.randomUUID().toString()), 201);
      assertNotEquals(attempt, next.path("clientAttemptId").asText());
      assertEquals(2, count("game_challenges", "assignment_id", assignment));
    }
  }

  private void setLock(MockHttpSession admin, String classId, boolean locked) throws Exception {
    mvc.perform(put("/api/admin/classes/{id}/lock", classId).session(admin).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(Map.of("locked", locked))))
        .andExpect(status().isOk());
  }

  @Test void timingOptInReturnsPersonalDeadlineWithoutStartingAnAttempt() throws Exception {
    try (var data = scenario()) {
      var work = data.challenge("Active");
      var request = get("/api/game/me/assignment-lesson-access").header("Authorization", data.token)
          .param("assignmentId", work).param("lessonId", LESSON);
      mvc.perform(request).andExpect(status().isNoContent());
      mvc.perform(jsonPost("/api/instructor/assignments/" + work + "/extend",
          Map.of("recipientUserIds", List.of(data.uid), "due", "2099-01-16", "dueTime", "00:00"))
          .session(data.teacher).with(csrf())).andExpect(status().is2xxSuccessful());
      var timing = read(request.param("timing", "true"), 200);
      assertEquals(Instant.parse("2099-01-15T17:00:00Z"), Instant.parse(timing.get("dueAt").asText()));
      assertTrue(Instant.parse(timing.get("serverTime").asText()).isBefore(Instant.parse(timing.get("dueAt").asText())));
      assertEquals(0, count("game_challenges", "assignment_id", work));
    }
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void writingFromAnotherDeviceSettlesTheGameButReadingReceiptsDoesNot(boolean log) throws Exception {
    try (var data = scenario()) {
      var work = data.challenge("Active");
      var first = challenge(data, work);
      submit(data, first).andExpect(status().isOk());
      mvc.perform(jsonPost(COMPLETIONS, first).header("Authorization", data.token)
          .header("X-Classroom-Device", "B")).andExpect(status().isOk());
      var second = challenge(data, work);
      var request = log
          ? put("/api/game/me/learning-attempts/{id}", second.get("clientAttemptId"))
              .param("format", "gameplay-v1").contentType("application/json")
              .content(json.writeValueAsString(gameplay(work, List.of(gameplayEvent(1, "started")))))
          : jsonPost(COMPLETIONS, second);
      mvc.perform(request.header("Authorization", data.token).header("X-Classroom-Device", "B"))
          .andExpect(status().isConflict());
      assertEquals("DEVICE_CHANGED", jdbc.queryForObject(
          "select end_reason from classroom_rights where work_id=? and user_id=?", String.class, work, data.uid));
      submit(data, second).andExpect(status().isConflict());
      assertEquals(1, count("accepted_attempts", "assignment_id", work));
    }
  }

  private Map<String, Object> scoredProof(Scenario data, String work, int points) throws Exception {
    var proof = challenge(data, work);
    // The server has a score. Graph still needs the separate action proof at POST.
    jdbc.update("""
        insert into learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status)
        values (?,?,?,'{}',clock_timestamp(),'completed')
        """, data.uid, proof.get("clientAttemptId"), LESSON);
    jdbc.update("""
        insert into game_stage_scores(user_id,client_attempt_id,lesson_id,stage,time_score,stars,valid_moves,
                                      verified_errors,terminal,ranked,earned_at)
        values (?,?,?,1,?,3,4,0,true,false,clock_timestamp())
        """, data.uid, proof.get("clientAttemptId"), LESSON, points);
    return proof;
  }

  @Test void improvementReceivedBeforeCloseSurvivesTheWriterLockAndLateProofIsRefused() throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      var work = data.challenge("Active");
      submit(data, scoredProof(data, work, 800)).andExpect(status().isOk());
      var timely = scoredProof(data, work, 900);
      var late = scoredProof(data, work, 950);
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var request = pool.submit(() -> httpStatus(submit(data, timely)));
        try {
          waitForBlockedRequest(blocker, request);
          assertEquals(204, pool.submit(() -> httpStatus(close(data, work))).get(8, TimeUnit.SECONDS));
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return request;
      });
      assertEquals(200, pending.get(8, TimeUnit.SECONDS));
      submit(data, timely).andExpect(status().isOk());
      submit(data, late).andExpect(status().isConflict());
      var grade = read(get("/api/instructor/classes/" + data.cid + "/gradebook").session(data.teacher), 200);
      assertEquals(90, grade.at("/students/0/results/0/score").asInt());
      assertEquals(2, count("accepted_attempts", "assignment_id", work));
      assertEquals(1, jdbc.queryForObject("select count(*) from classroom_notices where work_id=? and kind='SET_COMPLETED'",
          Integer.class, work));
    }
  }

  private JsonNode gameGrade(Scenario data) throws Exception {
    return read(get("/api/instructor/classes/" + data.cid + "/gradebook").session(data.teacher), 200)
        .at("/students/0/results/0");
  }

  @Test void gameReceiptArrivingBeforeReplacementKeepsItsScoreWithoutConsumingNewRight() throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      var work = data.challenge("Active");
      submit(data, scoredProof(data, work, 800)).andExpect(status().isOk());
      var timely = scoredProof(data, work, 900);
      var late = scoredProof(data, work, 950);
      var actions = "/api/instructor/assignments/" + work;
      var stages = Map.of(LESSON, List.of(1));
      for (String state : List.of("VERIFYING","CONFIRMED"))
        mvc.perform(jsonPost(actions+"/incident",Map.of("reason","QA","status",state,
            "stages",stages,"recipientUserIds",List.of(data.uid))).session(data.teacher).with(csrf()))
            .andExpect(status().isNoContent());
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var request = pool.submit(() -> httpStatus(submit(data, timely)));
        try {
          waitForBlockedRequest(blocker, request);
          var replacement = pool.submit(() -> httpStatus(mvc.perform(jsonPost(actions+"/replacement",
              Map.of("reason","Verified technical issue","stages",stages,
                  "recipientUserIds",List.of(data.uid))).session(data.teacher).with(csrf()))));
          assertEquals(204,replacement.get(8,TimeUnit.SECONDS));
        } catch (Exception e) { throw new IllegalStateException(e); }
        return request;
      });
      assertEquals(200,pending.get(8,TimeUnit.SECONDS));
      submit(data,late).andExpect(status().isConflict());
      assertEquals(90,gameGrade(data).path("score").asInt());
      close(data,work).andExpect(status().isConflict());
      submit(data,scoredProof(data,work,850)).andExpect(status().isOk());
      close(data,work).andExpect(status().isNoContent());
      assertEquals(90,gameGrade(data).path("score").asInt());
      assertEquals(3,count("accepted_attempts","assignment_id",work));
      assertEquals(1,jdbc.queryForObject("select count(*) from classroom_notices where work_id=? and kind='SET_COMPLETED'",
          Integer.class,work));
    }
  }

  @Test void recoverOnlyTheVerifiedTerminalScoreOfTheSameClassroomReceipt() throws Exception {
    try (var data = scenario()) {
      var work = data.challenge("Active");
      var proof = scoredProof(data,work,900);
      submit(data,proof).andExpect(status().isOk());
      scoredProof(data,work,950); // A score without an accepted proof is not a receipt.
      assertEquals(1,jdbc.update("update accepted_attempts set score=null,time_score=null where assignment_id=?",work));
      assertEquals(90,gameGrade(data).path("score").asInt());
      submit(data,proof).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore.score").value(900));
      close(data,work).andExpect(status().isNoContent());
      assertEquals(90,gameGrade(data).path("score").asInt());
      var learner=read(get("/api/learner/assignments/"+work).header("Authorization",data.token),200);
      assertEquals(90,learner.path("score").asInt());
      assertFalse(learner.path("missingScore").asBoolean());
      assertEquals(1,count("accepted_attempts","assignment_id",work));
    }
  }

  @Test void closedChallengePreservesResultAndRejectsNewCompletionAndLogEvents() throws Exception {
    try (var data = scenario()) {
      String id = data.challenge("Active");
      var access = get("/api/game/me/assignment-lesson-access").header("Authorization", data.token)
          .header("X-Classroom-Device", DEVICE).header("X-Classroom-Playing", "true")
          .param("assignmentId", id).param("lessonId", "graph-basics");
      mvc.perform(access).andExpect(status().isNoContent());
      var report = get("/api/instructor/classes/{classId}/assignments/{assignmentId}/results", data.cid, id)
          .session(data.teacher);
      mvc.perform(report).andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].assignment.assignedItems").value(1))
          .andExpect(jsonPath("$.items[0].assignment.completedItems").value(0));
      var accepted = challenge(data, id);
      close(data, id).andExpect(status().isConflict());
      var pending = new HashMap<>(accepted);
      pending.put("clientAttemptId", UUID.randomUUID().toString());
      String logId = UUID.randomUUID().toString();
      var start = gameplay(id, List.of(gameplayEvent(1, "action")));
      upload(data, logId, start).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
      submit(data, accepted).andExpect(status().isOk()).andExpect(jsonPath("$.completed['graph-basics']").doesNotExist());
      mvc.perform(report).andExpect(status().isOk())
          .andExpect(jsonPath("$.items[0].assignment.reception").value("OPEN"))
          .andExpect(jsonPath("$.items[0].assignment.completedItems").value(1));
      var before = read(get("/api/learner/assignments/" + id).header("Authorization", data.token), 200);
      var instructorBefore = classProgress(data);
      String timestamp = completionTime(data, id);
      close(data, id).andExpect(status().isNoContent());
      mvc.perform(access).andExpect(status().isConflict());
      submit(data, pending).andExpect(status().isConflict());
      submit(data, accepted).andExpect(status().isOk());
      mvc.perform(report).andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].assignment.reception").value("CLOSED"))
          .andExpect(jsonPath("$.items[0].assignment.completedItems").value(1));
      var after = read(get("/api/learner/assignments/" + id).header("Authorization", data.token), 200);
      assertEquals("Active", before.path("status").asText());
      assertTrue(before.path("canPlay").asBoolean());
      assertTrue(before.path("allowRetake").asBoolean());
      assertTrue(before.path("completed").asBoolean());
      assertEquals("Closed", after.path("status").asText());
      assertFalse(after.path("canPlay").asBoolean(true));
      assertTrue(after.path("completed").asBoolean());
      // A completion proof without timing evidence remains completed while the grade is investigated.
      assertFalse(before.hasNonNull("score"));
      assertEquals("VERIFYING",after.path("reason").asText());
      assertFalse(after.hasNonNull("score"));
      for (String next : List.of("CONFIRMED","FINAL_LOSS"))
        mvc.perform(jsonPost("/api/instructor/assignments/"+id+"/incident",Map.of("recipientUserIds",List.of(data.uid),
            "status",next,"reason","No remaining timing record")).session(data.teacher).with(csrf()))
            .andExpect(status().isNoContent());
      after=read(get("/api/learner/assignments/"+id).header("Authorization",data.token),200);
      assertTrue(after.path("score").isNumber());
      assertEquals(0.0,after.path("score").doubleValue());
      assertEquals("MISSING_SCORE",after.path("reason").asText());
      assertEquals(before.path("completedLessonIds"), after.path("completedLessonIds"));
      assertEquals(instructorBefore, classProgress(data));
      assertEquals(1, instructorBefore.path("completedLessons").asInt());
      assertEquals(timestamp, completionTime(data, id));
      assertEquals(timestamp, jdbc.queryForObject(
          "SELECT CAST(progress_completed_at AS text) FROM completion_records WHERE assignment_id IS NOT NULL AND progress_recorded AND assignment_id=? AND user_id=?",
          String.class, id, data.uid));
      var appended = gameplay(id, List.of(((List<?>) start.get("events")).getFirst(), gameplayEvent(2, "completed")));
      upload(data, logId, appended).andExpect(status().isConflict());
      upload(data, UUID.randomUUID().toString(), start).andExpect(status().isConflict());
      upload(data, logId, start).andExpect(status().isOk())
          .andExpect(jsonPath("$.acknowledgedSequence").value(1)).andExpect(jsonPath("$.status").value("in_progress"));
      mvc.perform(graphIssue(data, id)).andExpect(status().isConflict());
      assertEquals(1, count("assignment_completions", "assignment_id", id));
      assertEquals(0, count("practice_events", "user_id", data.uid));
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void challengeCloseAndSubmitSerializeInBothOrders(boolean closeFirst) throws Exception {
    try (var data = scenario()) {
      String id = data.challenge("Active");
      var proof = challenge(data, id);
      race(closeFirst, () -> httpStatus(close(data, id)), () -> httpStatus(submit(data, proof)),
          closeFirst ? 409 : 204, 200);
      assertEquals(1, count("assignment_completions", "assignment_id", id));
      assertEquals(1, count("assignment_progress", "assignment_id", id));
      assertEquals(0, count("practice_events", "user_id", data.uid));
      close(data, id).andExpect(status().isNoContent());
      submit(data, proof).andExpect(status().isOk());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void quizCloseAndSubmitSerializeAndKeepGradedAttempts(boolean closeFirst) throws Exception {
    try (var data = scenario()) {
      String quiz = data.quiz("Published");
      var original = quizClaim(data, quiz);
      if (closeFirst) {
        close(data, quiz).andExpect(status().isConflict());
        assertEquals(0, count("quiz_attempts", "quiz_id", quiz));
        mvc.perform(quizRequest(data, quiz, original)).andExpect(status().isCreated());
      } else {
        race(false, () -> httpStatus(close(data, quiz)), () -> httpStatus(mvc.perform(quizRequest(data, quiz, original))), 201);
      }
      assertEquals(1, count("quiz_attempts", "quiz_id", quiz));
      var history = read(get("/api/learner/assignments/" + quiz + "/attempts").header("Authorization", data.token), 200);
      var first = history.get(0);
      assertEquals(100, first.path("scorePercent").asInt());
      assertEquals(first, read(quizRequest(data, quiz, original), 201));
      var changed = new HashMap<>(original);
      changed.put("answers", List.of(Map.of("questionId", "q", "selectedOptionIds", List.of("b"))));
      assertEquals(first, read(quizRequest(data, quiz, changed), 201));
      changed.put("clientAttemptId",UUID.randomUUID());
      mvc.perform(quizRequest(data, quiz, changed)).andExpect(status().isConflict());
      assertEquals(100, classProgress(data).path("score").asInt());
      close(data, quiz).andExpect(status().isNoContent());
      mvc.perform(put("/api/instructor/quizzes/" + quiz).session(data.teacher).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(quizBody(data.cid, "Published", data.uid))))
          .andExpect(status().isBadRequest());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void concurrentRequestsReplayOneQuizButAllowIndependentGameAttempts(boolean quiz) throws Exception {
    try (var data = scenario(); var handles = Executors.newVirtualThreadPerTaskExecutor()) {
      String id = quiz ? data.quiz("Published") : data.challenge("Active");
      var submission = quiz ? quizClaim(data, id) : null;
      var ready = new CountDownLatch(2);
      Callable<Integer> start = () -> {
        var request = quiz ? quizRequest(data, id, submission) : graphIssue(data, id);
        ready.countDown();
        if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Attempt start gate timed out");
        return mvc.perform(request).andReturn().getResponse().getStatus();
      };
      var first = handles.submit(start);
      var second = handles.submit(start);
      assertEquals(List.of(201, 201), List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)));
      assertEquals(quiz ? 1 : 2, count(quiz ? "quiz_attempts" : "game_challenges",
          quiz ? "quiz_id" : "assignment_id", id));
    }
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void personalDeadlineKeepsTheTimelyGraphProofButRejectsANewHigherScore(boolean waitForGradebook) throws Exception {
    try (var data = scenario()) {
      String work = data.challenge("Active");
      var timely = scoredProof(data, work, 900);
      var late = scoredProof(data, work, 950);
      int responseStatus = gradeAfterPersonalDeadline(data, work, false, waitForGradebook, () -> httpStatus(submit(data, timely)));
      assertEquals(200, responseStatus);
      assertTrue(jdbc.queryForObject("""
          select a.completed_at < r.deadline from accepted_attempts a
          join classroom_rights r on (r.work_id,r.user_id)=(a.assignment_id,a.user_id)
          where a.assignment_id=? and a.client_attempt_id=? and a.receipt_recorded
          """, Boolean.class, work, timely.get("clientAttemptId")));

      // Both boards already have a stage score. Only one full action proof arrived in time.
      submit(data, late).andExpect(status().isBadRequest());
      classroomGames.expireDue(work);
      submit(data, timely).andExpect(status().isOk());
      assertEquals(90, gameGrade(data).path("score").asInt());
      assertEquals(1, count("accepted_attempts", "assignment_id", work));
      assertEquals(1, setNoticeCount(work));
    }
  }

  @Test void personalDeadlinePreservesQuizArrivalAndIgnoresLateAnswerChanges() throws Exception {
    try (var data = scenario()) {
      String work = data.quiz("Published");
      var timely = quizClaim(data, work);
      var receipt = gradeAfterPersonalDeadline(data, work, true, false, () -> read(quizRequest(data, work, timely), 201));
      assertEquals("SUBMITTED", receipt.path("reason").asText());
      assertEquals(100, receipt.path("score").asInt());
      assertTrue(jdbc.queryForObject("""
          select a.submitted_at=s.received_at and s.received_at < r.deadline from quiz_attempts a
          join quiz_sessions s on s.id=a.client_id
          join classroom_rights r on (r.work_id,r.user_id)=(a.quiz_id,a.user_id)
          where a.quiz_id=? and a.client_id=?
          """, Boolean.class, work, timely.get("clientAttemptId")));

      var changed = new HashMap<>(timely);
      changed.put("revision", 2);
      changed.put("answers", List.of(Map.of("questionId", "q", "selectedOptionIds", List.of("b"))));
      assertEquals(receipt, read(quizRequest(data, work, changed), 201));
      assertEquals(receipt, read(quizRequest(data, work, timely), 201));
      assertEquals(1, count("quiz_attempts", "quiz_id", work));
      assertEquals(1, count("classroom_notices", "work_id", work));
    }
  }

  private <T> T gradeAfterPersonalDeadline(Scenario data, String work, boolean quiz,
                                           boolean waitForGradebook, Callable<T> send) throws Exception {
    try (var pool = Executors.newSingleThreadExecutor()) {
      var pending = transaction.execute(tx -> {
        if (waitForGradebook) {
          jdbc.query("select pg_advisory_xact_lock(hashtextextended('av:assignment:' || ?,0))", rs -> {}, work);
        } else {
          jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        }
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var request = pool.submit(send);
        try {
          waitForBlockedRequest(blocker, request);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
        // Put the effective cutoff between arrival and grading without sleeping or closing the work.
        assertEquals(1, jdbc.update(quiz ? "update quizzes set due=current_date-2,due_time=null where id=?"
            : "update assignments set due=current_date-2,due_time=null where id=?", work));
        assertEquals(1, jdbc.update("""
            insert into classroom_rights(work_id,user_id,deadline,precise_deadline)
            values (?,?,clock_timestamp(),true)
            on conflict (work_id,user_id) do update set deadline=excluded.deadline,precise_deadline=true
            """, work, data.uid));
        return request;
      });
      return pending.get(8, TimeUnit.SECONDS);
    }
  }

  @Test void onTimeQuizSnapshotSurvivesCloseWhileGradingWaitsForPlayer() throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      String id = data.quiz("Published");
      var handIn = quizClaim(data, id);
      var pending = transaction.execute(tx -> {
        jdbc.queryForObject("select id from app_users where id=? for no key update", String.class, data.uid);
        int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var response = pool.submit(() -> read(quizRequest(data, id, handIn), 201));
        try {
          waitForBlockedRequest(blocker, response);
          assertEquals("SUBMITTED", jdbc.queryForObject(
              "select received_reason from quiz_sessions where quiz_id=? and ended_at is null", String.class, id));
          assertEquals(204, pool.submit(() -> httpStatus(close(data, id))).get(8, TimeUnit.SECONDS));
          return response;
        } catch (Exception error) {
          throw new IllegalStateException(error);
        }
      });
      JsonNode receipt = pending.get(8, TimeUnit.SECONDS);
      assertEquals(100, receipt.path("score").asInt());
      assertEquals("SUBMITTED", receipt.path("reason").asText());
      assertEquals(receipt, read(quizRequest(data,id,handIn),201));
      assertEquals(1, count("quiz_attempts","quiz_id",id));
    }
  }

  @Test void simultaneousGradebookExportsReturnTheSameOriginal() throws Exception {
    try (var data=scenario();var pool=Executors.newVirtualThreadPerTaskExecutor()) {
      String id=data.quiz("Published");
      mvc.perform(quizRequest(data,id,quizClaim(data,id))).andExpect(status().isCreated());
      close(data,id).andExpect(status().isNoContent());
      var sync=new CountDownLatch(2);
      String url="/api/instructor/classes/"+data.cid+"/export";
      Callable<byte[]> export=()->{
        sync.countDown();
        if(!sync.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Export start gate timed out");
        mvc.perform(post(url).session(data.teacher).with(csrf())).andExpect(status().isNoContent());
        return mvc.perform(get(url).session(data.teacher)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
      };
      var a=pool.submit(export);
      var b=pool.submit(export);
      org.junit.jupiter.api.Assertions.assertArrayEquals(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
      assertEquals(1,jdbc.queryForObject("select count(*) from classroom_exports where class_id=?",Integer.class,data.cid));
    }
  }

  @Test void concurrentQuizPublicationRetriesUseOneQuizAndOneRecipient() throws Exception {
    try (var data = scenario(); var handles = Executors.newVirtualThreadPerTaskExecutor()) {
      var body = new HashMap<>(quizBody(data.cid, "Published", data.uid));
      body.put("publishRequestId", UUID.randomUUID());
      var ready = new CountDownLatch(2);
      Callable<String> publish = () -> {
        ready.countDown();
        if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Publication start gate timed out");
        return read(jsonPost("/api/instructor/quizzes", body).session(data.teacher).with(csrf()), 201)
            .path("id").asText();
      };
      var first = handles.submit(publish);
      var second = handles.submit(publish);
      String id = first.get(15, TimeUnit.SECONDS);
      assertEquals(id, second.get(15, TimeUnit.SECONDS));
      assertEquals(1, count("quizzes", "class_id", data.cid));
      assertEquals(1, count("quiz_recipients", "quiz_id", id));
    }
  }

  @Test void simultaneousSupplementalDeliveriesAddExactlyOneRecipient() throws Exception {
    try (var extra = scenario(); var data = scenario(); var handles = Executors.newVirtualThreadPerTaskExecutor()) {
      jdbc.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), data.cid, extra.uid);
      String quiz = data.quiz("Published");
      String path = "/api/instructor/classes/" + data.cid + "/quizzes/" + quiz + "/recipients";
      var body = Map.of("recipientUserIds", List.of(extra.uid));
      var ready = new CountDownLatch(2);
      Callable<JsonNode> deliver = () -> {
        ready.countDown();
        if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Delivery start gate timed out");
        return read(jsonPost(path, body).session(data.teacher).with(csrf()), 200);
      };
      var first = handles.submit(deliver);
      var second = handles.submit(deliver);
      assertEquals(2, first.get(15, TimeUnit.SECONDS).path("recipientCount").asInt());
      assertEquals(2, second.get(15, TimeUnit.SECONDS).path("recipientCount").asInt());
      assertEquals(2, count("quiz_recipients", "quiz_id", quiz));
      close(data, quiz).andExpect(status().isConflict());
      jdbc.update("UPDATE quizzes SET due = DATE '2000-01-01' WHERE id=?", quiz);
      close(data, quiz).andExpect(status().isNoContent());
      mvc.perform(get(path).session(data.teacher)).andExpect(status().isConflict());
      mvc.perform(jsonPost(path, body).session(data.teacher).with(csrf())).andExpect(status().isConflict());
    }
  }

  @Test void mapPlayCannotCreateAssignmentCreditWhileAssignmentIsOpen() throws Exception {
    try (var data = scenario()) {
      String id = data.challenge("Active");
      var freePlay = challenge(data, null);
      submit(data, freePlay).andExpect(status().isOk()).andExpect(jsonPath("$.completed['graph-basics']").value(true));
      assertEquals(0, count("assignment_completions", "assignment_id", id));
      assertEquals(0, count("assignment_progress", "assignment_id", id));
    }
  }

  @Test void closingWaitsForTheSelectedAssignmentCreditToCommit() throws Exception {
    try (var data = scenario()) {
      String id = data.challenge("Active");
      var proof = challenge(data, id);
      race(false, () -> httpStatus(close(data, id)), () -> httpStatus(submit(data, proof)), 200);
      assertEquals(1, count("assignment_completions", "assignment_id", id));
      assertEquals(1, count("assignment_progress", "assignment_id", id));
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void classroomArchiveAndChallengeSubmitSerializeInBothOrders(boolean archiveFirst) throws Exception {
    try (var data = scenario()) {
      String assignment = data.challenge("Active");
      // This ordinary submission has a complete timing receipt, not an unresolved loss.
      var proof = scoredProof(data, assignment, 800);
      race(archiveFirst, () -> httpStatus(mvc.perform(delete("/api/instructor/classes/{id}", data.cid)
              .session(data.teacher).with(csrf()))), () -> httpStatus(submit(data, proof)), 409, 200);
      assertEquals(1, count("assignment_completions", "assignment_id", assignment));
      assertEquals(1, count("assignment_progress", "assignment_id", assignment));
      assertEquals(1, count("enrollments", "class_id", data.cid));
      submit(data, proof).andExpect(status().isOk());
      close(data, assignment).andExpect(status().isNoContent());
      mvc.perform(delete("/api/instructor/classes/{id}", data.cid).session(data.teacher).with(csrf()))
          .andExpect(status().isNoContent());
    }
  }

  @Test void insertionLaunchWaitsForDeliveryBeforeLockingTheAlgorithm() throws Exception {
    try (var data = scenario(); var pool = Executors.newFixedThreadPool(2)) {
      String id = read(jsonPost("/api/instructor/assignments", Map.of("classId", data.cid,
          "title", "Insertion " + data.cid, "description", "", "status", "Active",
          "due", LocalDate.now().plusDays(7), "lessonIds", List.of("insertion")))
          .session(data.teacher).with(csrf()), 201).path("id").asText();
      var locked = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var blocker = new AtomicInteger();
      var delivery = pool.submit(() -> transaction.executeWithoutResult(ignored -> {
        // A delivery holds the classroom while checking the algorithms it will publish.
        blocker.set(jdbc.queryForObject("SELECT pg_backend_pid() FROM classrooms WHERE id=? FOR UPDATE",
            Integer.class, data.cid));
        locked.countDown();
        try {
          assertTrue(release.await(15, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
        assertEquals("insertion", jdbc.queryForObject(
            "SELECT id FROM algorithms WHERE id='insertion' FOR SHARE NOWAIT", String.class));
      }));
      try {
        assertTrue(locked.await(10, TimeUnit.SECONDS));
        String versionCount = "SELECT count(*) FROM lesson_scoring_versions";
        int versionsBefore = jdbc.queryForObject(versionCount, Integer.class);
        var issue = pool.submit(() -> transaction.execute(status -> {
          // First issuance may create a global scoring version. Keep it local to this lock test.
          status.setRollbackOnly();
          try {
            return httpStatus(mvc.perform(post("/api/game/me/sort-challenges")
                .header("X-Classroom-Device", DEVICE)
                .header("Authorization", data.token).param("lessonId", "insertion").param("assignmentId", id)
                .param("clientRequestId", UUID.randomUUID().toString())));
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        }));
        waitForBlockedRequest(blocker.get(), issue);
        release.countDown();
        delivery.get(10, TimeUnit.SECONDS);
        assertEquals(201, issue.get(10, TimeUnit.SECONDS));
        assertEquals(versionsBefore, jdbc.queryForObject(versionCount, Integer.class));
      } finally {
        release.countDown();
      }
    }
  }

  private void waitForBlockedRequest(int blocker, java.util.concurrent.Future<?> request) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    while (System.nanoTime() < deadline && !request.isDone()) {
      if (Boolean.TRUE.equals(jdbc.queryForObject("""
          SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
          """, Boolean.class, blocker))) return;
      Thread.sleep(25);
    }
    fail("The other HTTP request must be blocked by the first database transaction");
  }

  private void race(boolean closeFirst, Callable<Integer> close, Callable<Integer> submit, int success) throws Exception {
    race(closeFirst, close, submit, 204, success);
  }

  private void race(boolean closeFirst, Callable<Integer> close, Callable<Integer> submit,
                    int expectedClose, int expectedSubmit) throws Exception {
    var firstApplied = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var blocker = new AtomicInteger();
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> transaction.execute(ignored -> {
        blocker.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
        try {
          int response = (closeFirst ? close : submit).call();
          // A rejected lifecycle operation rolls back. Keep the lock until the competing call is queued.
          if (response >= 400) ignored.setRollbackOnly();
          firstApplied.countDown();
          if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release gate timed out");
          return response;
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      }));
      assertTrue(firstApplied.await(10, TimeUnit.SECONDS));
      var second = pool.submit(closeFirst ? submit : close);
      waitForBlockedRequest(blocker.get(), second);
      release.countDown();
      assertEquals(closeFirst ? expectedClose : expectedSubmit, first.get(10, TimeUnit.SECONDS));
      assertEquals(closeFirst ? expectedSubmit : expectedClose, second.get(10, TimeUnit.SECONDS));
    } finally {
      release.countDown();
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  private Scenario scenario() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = read(jsonPost("/api/instructor/classes", Map.of("name", "Close " + UUID.randomUUID(),
        "description", "", "topicId", "graphs", "level", "basic")).session(teacher).with(csrf()), 201);
    var learner = read(jsonPost("/api/game/auth/register", Map.of("email", "close-" + UUID.randomUUID() + "@example.test",
        "password", "Learner@Test123", "fullName", "Close learner")), 201);
    var data = new Scenario(teacher, classroom.path("id").asText(), learner.path("userId").asText(),
        "Bearer " + learner.path("token").asText());
    try {
      read(jsonPost("/api/learner/classes/join", Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())))
          .header("Authorization", data.token), 201);
      return data;
    } catch (Exception | AssertionError e) {
      data.close();
      throw e;
    }
  }

  private final class Scenario implements AutoCloseable {
    private final MockHttpSession teacher;
    private final String cid;
    private final String uid;
    private final String token;

    Scenario(MockHttpSession teacher, String cid, String uid, String token) {
      this.teacher = teacher;
      this.cid = cid;
      this.uid = uid;
      this.token = token;
    }

    String challenge(String status) throws Exception {
      return read(jsonPost("/api/instructor/assignments", Map.of("classId", cid, "title", status + " Graph " + cid,
          "description", "", "status", status, "due", LocalDate.now().plusDays(7), "lessonIds", List.of(LESSON)))
          .session(teacher).with(csrf()), 201).path("id").asText();
    }

    String quiz(String status) throws Exception {
      return read(jsonPost("/api/instructor/quizzes", quizBody(cid, status, uid)).session(teacher).with(csrf()), 201)
          .path("id").asText();
    }

    @Override
    public void close() {
      transaction.executeWithoutResult(ignored -> {
        for (String table : List.of("player_achievements", "quiz_attempts", "completion_records", "accepted_attempts", "learning_attempts", "game_challenges")) {
          jdbc.update("DELETE FROM " + table + " WHERE user_id=?", uid);
        }
        jdbc.update("DELETE FROM enrollments WHERE user_id=?", uid);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", uid);
        jdbc.update("DELETE FROM classrooms WHERE id=?", cid);
        jdbc.update("DELETE FROM app_users WHERE id=?", uid);
      });
    }
  }

  private MockHttpSession login(String email, String password) throws Exception {
    return (MockHttpSession) mvc.perform(jsonPost("/api/auth/login", Map.of("email", email, "password", password)).with(csrf()))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
  }

  private MockHttpServletRequestBuilder closeRequest(String id) {
    return post("/api/instructor/assignments/{id}/close", id).with(csrf())
        .contentType("application/json").content("{\"reason\":\"End of assessment\"}");
  }

  private ResultActions close(Scenario data, String id) throws Exception {
    return mvc.perform(closeRequest(id).session(data.teacher));
  }

  private MockHttpServletRequestBuilder graphIssue(Scenario data, String assignment) {
    var request = post("/api/game/me/graph-challenges").header("Authorization", data.token)
        .param("lessonId", LESSON).param("client", "web").param("level", "0");
    if (assignment != null) request.param("assignmentId", assignment).header("X-Classroom-Device", DEVICE);
    return request;
  }

  private Map<String, Object> challenge(Scenario data, String assignment) throws Exception {
    var issued = read(graphIssue(data, assignment), 201);
    var proof = new HashMap<String, Object>(Map.of("clientAttemptId", issued.path("clientAttemptId").asText(),
        "lessonId", LESSON, "stage", 1, "actions", ROADS));
    if (assignment != null) proof.put("assignmentId", assignment);
    return proof;
  }

  private ResultActions submit(Scenario data, Map<String, Object> proof) throws Exception {
    return mvc.perform(jsonPost(COMPLETIONS, proof).header("Authorization", data.token)
        .header("X-Classroom-Device", DEVICE));
  }

  private ResultActions upload(Scenario data, String logId, Map<String, Object> payload) throws Exception {
    return mvc.perform(put("/api/game/me/learning-attempts/{id}", logId).param("format", "gameplay-v1")
        .header("X-Classroom-Device", DEVICE)
        .header("Authorization", data.token).contentType("application/json").content(json.writeValueAsString(payload)));
  }

  private Map<String, Object> gameplay(String id, List<?> events) {
    return Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1", "lessonId", LESSON,
        "mode", "play", "source", "classroom", "assignmentId", id, "difficulty", "hard",
        "stage", 1, "startedAt", "2026-01-01T10:00:00Z", "events", events);
  }

  private Map<String, Object> gameplayEvent(int sequence, String kind) {
    var event = new HashMap<String, Object>(Map.of("eventId", UUID.randomUUID(), "sequence", sequence,
        "kind", kind, "elapsedMs", sequence, "occurredAt", Instant.parse("2026-01-01T10:00:01Z")));
    if ("action".equals(kind)) event.put("action", "build");
    return event;
  }

  private static Map<String, Object> quizBody(String cid, String status, String uid) {
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "A is correct", "points", 5);
    return Map.of("classId", cid, "title", status + " Quiz", "description", "", "status", status,
        "due", LocalDate.now().plusDays(7), "questions", List.of(question), "materialIds", List.of(),
        "recipientUserIds", List.of(uid));
  }

  private Map<String, Object> quizClaim(Scenario data, String quiz) throws Exception {
    var session = read(jsonPost("/api/learner/assignments/" + quiz + "/start", Map.of("deviceId","device"))
        .header("Authorization", data.token), 200);
    return Map.of("clientAttemptId", session.path("clientAttemptId").asText(), "deviceId","device","revision",1,
        "answers", List.of(Map.of("questionId", "q", "selectedOptionIds", List.of("a"))));
  }

  private MockHttpServletRequestBuilder quizRequest(Scenario data, String quiz, Object body) throws Exception {
    return jsonPost("/api/learner/assignments/" + quiz + "/attempts", body).header("Authorization", data.token);
  }

  private MockHttpServletRequestBuilder jsonPost(String path, Object body) throws Exception {
    return post(path).contentType("application/json").content(json.writeValueAsString(body));
  }

  private int httpStatus(ResultActions result) {
    return result.andReturn().getResponse().getStatus();
  }

  private JsonNode read(MockHttpServletRequestBuilder request, int code) throws Exception {
    return json.readTree(mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsString());
  }

  private JsonNode item(JsonNode rows, String id) {
    for (JsonNode row : rows) if (id.equals(row.path("id").asText())) return row;
    throw new AssertionError("Missing row " + id);
  }

  private JsonNode classProgress(Scenario data) throws Exception {
    var state = read(get("/api/instructor/state").session(data.teacher), 200);
    for (JsonNode row : state.path("students")) if (data.cid.equals(row.path("classId").asText())) return row;
    throw new AssertionError("Missing student in classroom " + data.cid);
  }

  private int count(String table, String key, String value) {
    String source = switch (table) {
      case "assignment_completions" -> "completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND ";
      case "assignment_progress" -> "completion_records WHERE assignment_id IS NOT NULL AND progress_recorded AND ";
      case "practice_events" -> "accepted_attempts WHERE practice_event_id IS NOT NULL AND ";
      default -> table + " WHERE ";
    };
    return jdbc.queryForObject("SELECT COUNT(*) FROM " + source + key + "=?", Integer.class, value);
  }

  private String completionTime(Scenario data, String id) {
    return jdbc.queryForObject("SELECT CAST(completed_at AS text) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",
        String.class, id, data.uid);
  }
}
