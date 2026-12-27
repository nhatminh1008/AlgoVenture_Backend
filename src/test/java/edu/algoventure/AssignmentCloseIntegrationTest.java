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
  private static final String COMPLETIONS = "/api/game/me/completions";
  private static final List<Map<String, Object>> ROADS = List.of(0, 2, 5, 9).stream()
      .map(index -> Map.<String, Object>of("action", "build", "index", index)).toList();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;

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
  void concurrentDeliveriesReplayTheSameIntentAndRejectOverlappingNewIntents(boolean sameIntent) throws Exception {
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
        assertEquals(sameIntent ? List.of(201, 201) : List.of(201, 409),
            results.stream().map(MockHttpServletResponse::getStatus).sorted().toList());
        String assignmentId = jdbc.queryForObject("SELECT id FROM assignments WHERE assignment_template_id=?",
            String.class, template);
        var storedRequestId = jdbc.queryForObject("SELECT delivery_request_id FROM assignments WHERE id=?", UUID.class, assignmentId);
        var winningPayload = storedRequestId.equals(payload.get("deliveryRequestId")) ? payload : otherPayload;
        for (var response : results.stream().filter(result -> result.getStatus() == 201).toList()) {
          assertEquals(assignmentId, json.readTree(response.getContentAsString()).path("id").asText());
        }
        assertEquals(assignmentId, read(jsonPost(path, winningPayload).session(data.teacher).with(csrf()), 201)
            .path("id").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM assignment_recipients WHERE assignment_id=?",
            Integer.class, assignmentId));
        var newIntent = new HashMap<>(payload);
        newIntent.put("deliveryRequestId", UUID.randomUUID());
        mvc.perform(jsonPost(path, newIntent).session(data.teacher).with(csrf())).andExpect(status().isConflict());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE assignment_template_id=?",
            Integer.class, template));
        mvc.perform(delete("/api/instructor/classes/{id}", data.cid).session(data.teacher).with(csrf()))
            .andExpect(status().isNoContent());
        assertEquals(assignmentId, read(jsonPost(path, winningPayload).session(data.teacher).with(csrf()), 201)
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
        close(data, draft).andExpect(status().isConflict());
        close(data, quizDraft).andExpect(status().isConflict());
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
          .param("assignmentId", assignment).param("lessonId", LESSON))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      mvc.perform(graphIssue(data, assignment).param("clientRequestId", key))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      setLock(admin, data.cid, false);
      var retry = read(graphIssue(data, assignment).param("clientRequestId", key), 201);
      assertEquals(attempt, retry.path("clientAttemptId").asText());
      mvc.perform(graphIssue(data, assignment).param("clientRequestId", UUID.randomUUID().toString()))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHALLENGE_UNAVAILABLE"));

      setLock(admin, data.cid, true);
      submit(data, proof).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
      setLock(admin, data.cid, false);
      submit(data, proof).andExpect(status().isOk());
      submit(data, proof).andExpect(status().isOk());
      assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=?",
          Integer.class, data.uid, attempt));
    }
  }

  private void setLock(MockHttpSession admin, String classId, boolean locked) throws Exception {
    mvc.perform(put("/api/admin/classes/{id}/lock", classId).session(admin).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(Map.of("locked", locked))))
        .andExpect(status().isOk());
  }

  @Test void closedChallengePreservesResultAndRejectsNewCompletionAndLogEvents() throws Exception {
    try (var data = scenario()) {
      String id = data.challenge("Active");
      var access = get("/api/game/me/assignment-lesson-access").header("Authorization", data.token)
          .param("assignmentId", id).param("lessonId", "graph-basics");
      mvc.perform(access).andExpect(status().isNoContent());
      var report = get("/api/instructor/classes/{classId}/assignments/{assignmentId}/results", data.cid, id)
          .session(data.teacher);
      mvc.perform(report).andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].assignment.assignedItems").value(1))
          .andExpect(jsonPath("$.items[0].assignment.completedItems").value(0));
      var accepted = challenge(data, id);
      mvc.perform(graphIssue(data, id)).andExpect(status().isConflict());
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
      assertEquals(before, read(get("/api/learner/assignments/" + id).header("Authorization", data.token), 200));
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
      race(closeFirst, () -> httpStatus(close(data, id)), () -> httpStatus(submit(data, proof)), 200);
      assertEquals(closeFirst ? 0 : 1, count("assignment_completions", "assignment_id", id));
      assertEquals(closeFirst ? 0 : 1, count("assignment_progress", "assignment_id", id));
      assertEquals(0, count("practice_events", "user_id", data.uid));
      submit(data, proof).andExpect(closeFirst ? status().isConflict() : status().isOk());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void quizCloseAndSubmitSerializeAndKeepGradedAttempts(boolean closeFirst) throws Exception {
    try (var data = scenario()) {
      String quiz = data.quiz("Published");
      var original = quizClaim(0);
      race(closeFirst, () -> httpStatus(close(data, quiz)), () -> httpStatus(mvc.perform(quizRequest(data, quiz, original))), 201);
      assertEquals(closeFirst ? 0 : 1, count("quiz_attempts", "quiz_id", quiz));
      mvc.perform(quizRequest(data, quiz, quizClaim(0))).andExpect(status().isConflict());
      var history = read(get("/api/learner/assignments/" + quiz + "/attempts").header("Authorization", data.token), 200);
      if (closeFirst) {
        assertTrue(history.isEmpty());
        mvc.perform(quizRequest(data, quiz, original)).andExpect(status().isConflict());
      } else {
        var first = history.get(0);
        assertEquals(100, first.path("scorePercent").asInt());
        assertEquals(first, read(quizRequest(data, quiz, original), 201));
        var changed = new HashMap<>(original);
        changed.put("answers", List.of(Map.of("questionId", "q", "selectedIndex", 1)));
        assertEquals(first, read(quizRequest(data, quiz, changed), 201));
        assertEquals(100, classProgress(data).path("score").asInt());
      }
      close(data, quiz).andExpect(status().isNoContent());
      mvc.perform(put("/api/instructor/quizzes/" + quiz).session(data.teacher).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(quizBody(data.cid, "Published", data.uid))))
          .andExpect(status().isBadRequest());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void concurrentNewAttemptsConsumeExactlyOneSlot(boolean quiz) throws Exception {
    try (var data = scenario(); var handles = Executors.newVirtualThreadPerTaskExecutor()) {
      String id = quiz ? data.quiz("Published") : data.challenge("Active");
      var ready = new CountDownLatch(2);
      Callable<Integer> start = () -> {
        var request = quiz ? quizRequest(data, id, quizClaim(0)) : graphIssue(data, id);
        ready.countDown();
        if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Attempt start gate timed out");
        return mvc.perform(request).andReturn().getResponse().getStatus();
      };
      var first = handles.submit(start);
      var second = handles.submit(start);
      assertEquals(List.of(201, 409), List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
          .stream().sorted().toList());
      assertEquals(1, count(quiz ? "quiz_attempts" : "game_challenges", quiz ? "quiz_id" : "assignment_id", id));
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
      var proof = challenge(data, assignment);
      race(archiveFirst, () -> httpStatus(mvc.perform(delete("/api/instructor/classes/{id}", data.cid)
              .session(data.teacher).with(csrf()))), () -> httpStatus(submit(data, proof)), 200);
      assertEquals(archiveFirst ? 0 : 1, count("assignment_completions", "assignment_id", assignment));
      assertEquals(archiveFirst ? 0 : 1, count("assignment_progress", "assignment_id", assignment));
      assertEquals(1, count("enrollments", "class_id", data.cid));
      submit(data, proof).andExpect(archiveFirst ? status().isConflict() : status().isOk());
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
    var firstApplied = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var blocker = new AtomicInteger();
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> transaction.execute(ignored -> {
        blocker.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
        try {
          int response = (closeFirst ? close : submit).call();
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
      assertEquals(closeFirst ? 204 : success, first.get(10, TimeUnit.SECONDS));
      assertEquals(closeFirst ? 409 : 204, second.get(10, TimeUnit.SECONDS));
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
    return post("/api/instructor/assignments/{id}/close", id).with(csrf());
  }

  private ResultActions close(Scenario data, String id) throws Exception {
    return mvc.perform(closeRequest(id).session(data.teacher));
  }

  private MockHttpServletRequestBuilder graphIssue(Scenario data, String assignment) {
    var request = post("/api/game/me/graph-challenges").header("Authorization", data.token)
        .param("lessonId", LESSON).param("client", "web").param("level", "0");
    if (assignment != null) request.param("assignmentId", assignment);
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
    return mvc.perform(jsonPost(COMPLETIONS, proof).header("Authorization", data.token));
  }

  private ResultActions upload(Scenario data, String logId, Map<String, Object> payload) throws Exception {
    return mvc.perform(put("/api/game/me/learning-attempts/{id}", logId).param("format", "gameplay-v1")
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

  private static Map<String, Object> quizClaim(int answer) {
    return Map.of("clientAttemptId", UUID.randomUUID(), "answers", List.of(Map.of("questionId", "q", "selectedIndex", answer)));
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
