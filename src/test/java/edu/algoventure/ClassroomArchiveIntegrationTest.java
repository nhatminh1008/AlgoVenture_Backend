package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.repository.AssignmentRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassroomArchiveIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PersistenceFixture fixtures;
  @Autowired AssignmentRepository assignments;
  @Autowired DataSource dataSource;

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void migrationKeepsPopulatedClassAndGradedHistory() {
    String schema = "archive_" + UUID.randomUUID().toString().replace("-", "");
    var database = new JdbcTemplate(dataSource);
    try {
      Flyway.configure().dataSource(dataSource).schemas(schema).target("18").load().migrate();
      database.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status) "
          + "SELECT id,email,name,password_hash,role,status FROM public.app_users WHERE email='instructor@algoventure.edu'");
      database.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status) "
          + "SELECT 'student','archive-fixture@example.test','Student',password_hash,2,0 FROM public.app_users "
          + "WHERE email='instructor@algoventure.edu'");
      database.update("INSERT INTO " + schema + ".classrooms(id,instructor_id,name,name_key,description,topic_id,level,invite_code) "
          + "SELECT 'room',id,'Graphs','graphs','','graphs','basic','OLD12345' FROM " + schema
          + ".app_users WHERE email='instructor@algoventure.edu'");
      database.update("INSERT INTO " + schema + ".enrollments(id,class_id,user_id) VALUES ('member','room','student')");
      database.update("INSERT INTO " + schema + ".quizzes(id,class_id,title,description,status,questions) "
          + "VALUES ('quiz','room','Quiz','','Published','[]')");
      database.update("INSERT INTO " + schema + ".quiz_attempts(id,user_id,quiz_id,client_id,result,score) "
          + "VALUES ('attempt','student','quiz','client','{}',87)");

      assertEquals(1, Flyway.configure().dataSource(dataSource).schemas(schema).target("19").load().migrate().migrationsExecuted);
      assertEquals("OLD12345", database.queryForObject("SELECT invite_code FROM " + schema + ".classrooms "
          + "WHERE id='room' AND archived_at IS NULL", String.class));
      assertEquals(1, database.queryForObject("SELECT count(*) FROM " + schema + ".enrollments WHERE class_id='room'", Integer.class));
      assertEquals(87, database.queryForObject("SELECT score FROM " + schema + ".quiz_attempts WHERE id='attempt'", Integer.class));
      assertEquals("Published", database.queryForObject("SELECT status FROM " + schema + ".quizzes WHERE id='quiz'", String.class));
      Flyway.configure().dataSource(dataSource).schemas(schema).target("69").load().migrate();
      assertEquals(1, Flyway.configure().dataSource(dataSource).schemas(schema).target("70").load().migrate().migrationsExecuted);
      assertEquals(1, database.queryForObject("SELECT count(*) FROM " + schema + ".classroom_join_codes "
          + "WHERE code='OLD12345' AND classroom_id='room' AND issued_at IS NULL AND expires_at <= CURRENT_TIMESTAMP",
          Integer.class));
      assertEquals(1, database.queryForObject("SELECT count(*) FROM " + schema + ".enrollments WHERE class_id='room'", Integer.class));
    } finally {
      database.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test void adminCanOnlyViewAndToggleClassroomLock() throws Exception {
    var admin = login("admin@algoventure.edu");
    var owner = login("instructor@algoventure.edu");
    var original = classBody("Lockable classroom");
    mvc.perform(write(post("/api/admin/classes"), admin, original)).andExpect(status().isMethodNotAllowed());
    var classroom = read(write(post("/api/instructor/classes"), owner, original), 201);
    String id = classroom.path("id").asText();
    String path = "/api/admin/classes/" + id;
    String lock = path + "/lock";
    mvc.perform(write(put(path), admin, original)).andExpect(status().isNotFound());
    mvc.perform(write(put(lock), owner, Map.of("locked", true))).andExpect(status().isForbidden());
    mvc.perform(write(put(lock), admin, Map.of())).andExpect(status().isBadRequest());

    String archived = read(write(put(lock), admin, Map.of("locked", true)), 200).path("archivedAt").asText();
    assertFalse(archived.isBlank());
    assertEquals(archived, read(write(put(lock), admin, Map.of("locked", true)), 200).path("archivedAt").asText());
    mvc.perform(write(put("/api/instructor/classes/" + id), owner, original)).andExpect(status().isConflict());

    var reopened = read(write(put(lock), admin, Map.of("locked", false)), 200);
    assertFalse(reopened.hasNonNull("archivedAt"));
    assertFalse(reopened.has("inviteCode"));
    assertEquals(classroom.path("instructorId"), reopened.path("instructorId"));
    assertEquals(classroom.path("createdAt"), reopened.path("createdAt"));

    read(write(put(lock), admin, Map.of("locked", true)), 200);
    read(write(post("/api/instructor/classes"), owner, original), 201);
    mvc.perform(write(put(lock), admin, Map.of("locked", false))).andExpect(status().isConflict());
  }

  @Test void classroomCodeMustBeIssuedAndExpiresWithoutRenewal() throws Exception {
    var owner = login("instructor@algoventure.edu");
    var classroom = read(write(post("/api/instructor/classes"), owner, classBody("Temporary join code")), 201);
    String id = classroom.path("id").asText();
    String codePath = "/api/instructor/classes/" + id + "/join-code";
    assertFalse(classroom.has("inviteCode"));
    var initial = read(get(codePath).session(owner), 200);
    assertFalse(initial.hasNonNull("code"));
    assertFalse(initial.path("expired").asBoolean());
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM classroom_join_codes WHERE classroom_id=?", Integer.class, id));

    var issued = read(post(codePath).session(owner).with(csrf()), 200);
    String code = issued.path("code").asText();
    assertTrue(code.matches("[A-Z0-9]{8}"));
    assertEquals(Duration.ofMinutes(10), Duration.between(
        OffsetDateTime.parse(issued.path("serverTime").asText()), OffsetDateTime.parse(issued.path("expiresAt").asText())));
    var reloaded = read(get(codePath).session(owner), 200);
    var duplicate = read(post(codePath).session(owner).with(csrf()), 200);
    for (var response : List.of(reloaded, duplicate)) {
      assertEquals(code, response.path("code").asText());
      assertEquals(issued.path("expiresAt"), response.path("expiresAt"));
    }

    String member = register("temporary-code-member@example.test");
    String newcomer = register("temporary-code-newcomer@example.test");
    read(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", member), 201);
    fixtures.update("UPDATE classroom_join_codes SET expires_at = clock_timestamp() WHERE code=?", code);
    var expired = read(get(codePath).session(owner), 200);
    assertFalse(expired.hasNonNull("code"));
    assertTrue(expired.path("expired").asBoolean());
    assertEquals(1, fixtures.scalar("SELECT count(*) FROM classroom_join_codes WHERE classroom_id=?", Integer.class, id));
    assertEquals(1, fixtures.scalar("SELECT count(*) FROM enrollments WHERE class_id=?", Integer.class, id));

    var rejection = read(payload(post("/api/learner/classes/join"), Map.of("code", code))
        .header("Authorization", newcomer), 400);
    assertEquals("Mã tham gia đã hết hạn. Hãy xin mã mới từ giảng viên.", rejection.path("message").asText());
    String newCode = issueJoinCode(mvc, json, owner, id);
    assertNotEquals(code, newCode);
    read(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", newcomer), 400);
    read(payload(post("/api/learner/classes/join"), Map.of("code", newCode)).header("Authorization", newcomer), 201);
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void concurrentRequestsShareOneCodeAndExpiry() throws Exception {
    var owner = login("instructor@algoventure.edu");
    var classroom = read(write(post("/api/instructor/classes"), owner, classBody("Parallel code " + UUID.randomUUID())), 201);
    String id = classroom.path("id").asText();
    String path = "/api/instructor/classes/" + id + "/join-code";
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      var beforeIssue = read(get(path).session(owner), 200);
      assertFalse(beforeIssue.hasNonNull("code"));
      assertFalse(beforeIssue.path("expired").asBoolean());

      java.util.concurrent.Callable<JsonNode> issue = () -> {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) throw new AssertionError("Code issuance did not start");
        return read(post(path).session(owner).with(csrf()), 200);
      };
      var first = executor.submit(issue);
      var second = executor.submit(issue);
      assertTrue(ready.await(5, TimeUnit.SECONDS));
      start.countDown();
      var initial = first.get(10, TimeUnit.SECONDS);
      var duplicate = second.get(10, TimeUnit.SECONDS);
      assertTrue(initial.hasNonNull("code"));
      assertEquals(initial.path("code"), duplicate.path("code"));
      assertEquals(initial.path("expiresAt"), duplicate.path("expiresAt"));
      var reloaded = read(get(path).session(owner), 200);
      assertEquals(initial.path("code"), reloaded.path("code"));
      assertEquals(initial.path("expiresAt"), reloaded.path("expiresAt"));
      assertEquals(1, new JdbcTemplate(dataSource).queryForObject(
          "SELECT count(*) FROM classroom_join_codes WHERE classroom_id=?", Integer.class, id));
    } finally {
      new JdbcTemplate(dataSource).update("DELETE FROM classrooms WHERE id=?", id);
    }
  }

  @Test void studentResultsScopeMatchesProgressWithoutExportingQuestions() throws Exception {
    var owner = login("instructor@algoventure.edu");
    String cid = read(write(post("/api/instructor/classes"), owner, classBody("Export A")), 201).path("id").asText();
    String other = read(write(post("/api/instructor/classes"), owner, classBody("Export B")), 201).path("id").asText();
    String student = register("scoped-export@example.test");
    for (String room : List.of(cid, other)) {
      String code = issueJoinCode(mvc, json, owner, room);
      read(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", student), 201);
    }
    String uid = idOf("scoped-export@example.test");
    read(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "Only in A", uid)), 201);
    String path = "/api/instructor/student-results";
    var scoped = read(get(path).param("classId", cid).session(owner), 200);
    assertEquals(1, scoped.path("classes").size());
    assertEquals(cid, scoped.at("/classes/0/id").asText());
    assertEquals(1, scoped.path("students").size());
    assertEquals(cid, scoped.at("/students/0/classId").asText());
    assertTrue(scoped.at("/students/0/nextDue").isTextual());
    assertFalse(scoped.has("quizzes") || scoped.has("assignments") || scoped.has("sortPolicies"));
    var summary = read(get("/api/instructor/state").session(owner), 200);
    var all = read(get(path).session(owner), 200);
    assertEquals(summary.path("students"), all.path("students"));
    assertTrue(all.path("students").findValuesAsText("classId").contains(other));
    mvc.perform(get(path).param("classId", "unknown").session(owner)).andExpect(status().isNotFound());
    archive("/api/instructor/classes/" + cid, owner).andExpect(status().isNoContent());
    var archived = read(get(path).param("classId", cid).session(owner), 200);
    assertTrue(archived.at("/classes/0/archivedAt").isTextual());
    assertFalse(archived.at("/students/0/nextDue").isTextual());
  }

  @Test void archivedAssignmentsAndClassPreserveResultsAndStopNewWrites() throws Exception {
    var owner = login("instructor@algoventure.edu");
    var admin = login("admin@algoventure.edu");
    var classroom = read(write(post("/api/instructor/classes"), owner,
        classBody("Archive history class")), 201);
    String cid = classroom.path("id").asText();
    String code = issueJoinCode(mvc, json, owner, classroom.path("id").asText());
    String learner = register("archive-history@example.test");
    String outsider = register("archive-outsider@example.test");
    String uid = idOf("archive-history@example.test");
    read(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", learner), 201);

    String challenge = read(write(post("/api/instructor/assignments"), owner, challengeBody(cid, "Graph history")), 201).path("id").asText();
    String quiz = read(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "History quiz", uid)), 201).path("id").asText();
    String secondQuiz = read(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "Open until archive", uid)), 201).path("id").asText();
    var draftBody = new java.util.HashMap<>(challengeBody(cid, "Draft to delete"));
    draftBody.put("status", "Draft");
    String draft = read(write(post("/api/instructor/assignments"), owner, draftBody), 201).path("id").asText();
    archive("/api/instructor/assignments/" + draft, owner).andExpect(status().isNoContent());
    mvc.perform(get("/api/instructor/state").session(owner)).andExpect(status().isOk())
        .andExpect(jsonPath("$.assignments[?(@.id == '%s')]", draft).isEmpty());
    var accepted = graphProof(challenge, learner);
    var pending = new java.util.HashMap<>(accepted);
    pending.put("clientAttemptId", UUID.randomUUID().toString());
    submitGraph(accepted, learner).andExpect(status().isOk());
    var quizClaim = quizClaim();
    var quizResult = read(quizSubmit(quiz, quizClaim, learner), 201);
    var secondResult = read(quizSubmit(secondQuiz, quizClaim(), learner), 201);
    assertEquals(100, quizResult.path("scorePercent").asInt());
    String assignedAt = fixtures.scalar("SELECT CAST(completed_at AS text) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",
        String.class, challenge, uid);
    String report = "/api/instructor/state";
    var before = student(read(get(report).session(owner), 200), cid);
    assertEquals(1, before.path("completedLessons").asInt());
    assertEquals(100, before.path("score").asInt());

    String challengeDelete = "/api/instructor/assignments/" + challenge;
    String quizDelete = "/api/instructor/quizzes/" + quiz;
    archive(challengeDelete, admin).andExpect(status().isForbidden());
    archive(quizDelete, admin).andExpect(status().isForbidden());
    archive(challengeDelete, owner).andExpect(status().isNoContent());
    archive(quizDelete, owner).andExpect(status().isNoContent());
    var challengeArchivedAt = archiveTime("assignments", challenge);
    var quizArchivedAt = archiveTime("quizzes", quiz);
    assertNotNull(challengeArchivedAt);
    assertNotNull(quizArchivedAt);
    archive(challengeDelete, owner).andExpect(status().isNoContent());
    archive(quizDelete, owner).andExpect(status().isNoContent());
    assertEquals(challengeArchivedAt, archiveTime("assignments", challenge));
    assertEquals(quizArchivedAt, archiveTime("quizzes", quiz));
    mvc.perform(get(report).session(owner)).andExpect(status().isOk())
        .andExpect(jsonPath("$.assignments[?(@.id == '%s')].archivedAt", challenge).isNotEmpty())
        .andExpect(jsonPath("$.quizzes[?(@.id == '%s')].archivedAt", quiz).isNotEmpty());
    submitGraph(pending, learner).andExpect(status().isConflict());
    submitGraph(accepted, learner).andExpect(status().isOk());
    mvc.perform(graphIssue(challenge, learner)).andExpect(status().isConflict());
    mvc.perform(quizSubmit(quiz, quizClaim(), learner)).andExpect(status().isConflict());
    assertEquals(quizResult, read(quizSubmit(quiz, quizClaim, learner), 201));
    assertEquals(1, read(get("/api/learner/classes/" + cid + "/assignments").header("Authorization", learner), 200).size());

    String openChallenge = read(write(post("/api/instructor/assignments"), owner, challengeBody(cid, "Open graph challenge")), 201)
        .path("id").asText();
    var openProof = graphProof(openChallenge, learner);
    var gameAccess = get("/api/game/me/assignment-lesson-access").header("Authorization", learner)
        .param("assignmentId", openChallenge).param("lessonId", "graph-basics");
    mvc.perform(gameAccess).andExpect(status().isNoContent());
    String lockPath = "/api/admin/classes/" + cid + "/lock";
    read(write(put(lockPath), admin, Map.of("locked", true)), 200);
    mvc.perform(gameAccess).andExpect(status().isConflict());
    String classPath = "/api/instructor/classes/" + cid;
    archive(classPath, owner).andExpect(status().isNoContent());
    assertNotNull(archiveTime("classrooms", cid));
    assertNull(archiveTime("assignments", openChallenge));
    mvc.perform(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", outsider))
        .andExpect(status().isConflict());
    mvc.perform(delete("/api/learner/classes/" + cid).header("Authorization", learner))
        .andExpect(status().isConflict());
    mvc.perform(write(post("/api/instructor/assignments"), owner, challengeBody(cid, "Cannot deliver"))).andExpect(status().isConflict());
    mvc.perform(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "Cannot publish", uid))).andExpect(status().isConflict());
    submitGraph(openProof, learner).andExpect(status().isConflict());
    mvc.perform(quizSubmit(secondQuiz, quizClaim(), learner)).andExpect(status().isConflict());
    String recipients = classPath + "/quizzes/" + secondQuiz + "/recipients";
    mvc.perform(get(recipients).session(owner)).andExpect(status().isConflict());
    mvc.perform(write(post(recipients), owner, Map.of("recipientUserIds", List.of(uid))))
        .andExpect(status().isConflict());
    mvc.perform(get("/api/learner/assignments/" + challenge).header("Authorization", outsider)).andExpect(status().isNotFound());

    var history = read(get("/api/learner/assignments/" + challenge).header("Authorization", learner), 200);
    assertTrue(history.hasNonNull("archivedAt"));
    assertEquals("graph-basics", history.path("completedLessonIds").get(0).asText());
    assertEquals(quizResult, read(get("/api/learner/assignments/" + quiz + "/attempts").header("Authorization", learner), 200).get(0));
    assertEquals(secondResult, read(get("/api/learner/assignments/" + secondQuiz + "/attempts").header("Authorization", learner), 200).get(0));
    assertEquals(assignedAt, fixtures.scalar("SELECT CAST(progress_completed_at AS text) FROM completion_records WHERE assignment_id IS NOT NULL AND progress_recorded AND assignment_id=? AND user_id=?",
        String.class, challenge, uid));
    assertEquals(1, fixtures.scalar("SELECT count(*) FROM enrollments WHERE class_id=?", Integer.class, cid));
    var after = student(read(get(report).session(owner), 200), cid);
    assertEquals(before.path("completedLessons"), after.path("completedLessons"));
    assertEquals(before.path("score"), after.path("score"));

    read(write(put(lockPath), admin, Map.of("locked", false)), 200);
    mvc.perform(gameAccess).andExpect(status().isNoContent());
    submitGraph(openProof, learner).andExpect(status().isOk());
    mvc.perform(quizSubmit(secondQuiz, quizClaim(), learner)).andExpect(status().isConflict());
    mvc.perform(graphIssue(challenge, learner)).andExpect(status().isConflict());
    mvc.perform(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", outsider))
        .andExpect(status().isBadRequest());
    String newCode = issueJoinCode(mvc, json, owner, cid);
    mvc.perform(payload(post("/api/learner/classes/join"), Map.of("code", newCode)).header("Authorization", outsider))
        .andExpect(status().isCreated());
  }

  @Test void classroomBellUsesOfficialAwardsAndTheLatestVerifiedAttempt() throws Exception {
    String email = "bell-learner@example.test";
    String token = register(email);
    String outsider = register("bell-outsider@example.test");
    String studentId = idOf(email);
    var owner = login("instructor@algoventure.edu");
    var classroom = read(write(post("/api/instructor/classes"), owner, classBody("Bell class")), 201);
    read(payload(post("/api/learner/classes/join"), Map.of("code", issueJoinCode(mvc, json, owner, classroom.path("id").asText())))
        .header("Authorization", token), 201);
    String cid = classroom.path("id").asText();
    var task = new java.util.HashMap<>(challengeBody(cid, "Graph bell"));
    task.put("lessonIds", List.of("graph-basics", "bubble"));
    String assignment = read(write(post("/api/instructor/assignments"), owner, task), 201)
        .path("id").asText();
    var metadata = json.writeValueAsString(Map.of("source", "classroom", "mode", "play", "assignmentId", assignment));
    String id = UUID.randomUUID().toString();
    fixtures.update("""
        insert into learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, status, event_count)
        values (?, ?, 'graph-basics', ?, current_timestamp, 'timed_out', 1)
        """, studentId, id, metadata);
    fixtures.update("""
        insert into learning_interactions(user_id, client_attempt_id, sequence_no, event_id, kind, occurred_at, raw_event, evaluation)
        values (?, ?, 1, ?, 'timed_out', current_timestamp, '{}', '{}')
        """, studentId, id, UUID.randomUUID().toString());
    String path = "/api/learner/game-notifications";
    String detail = "/api/learner/assignments/" + assignment + "/challenge-feedback";
    assertEquals(0, read(get(path).header("Authorization", token), 200).size());
    assertEquals(0, read(get(detail).header("Authorization", token), 200).at("/lessons/0/timedOutStages").asInt(-1));
    fixtures.update("""
        update learning_interactions set evaluation='{"attemptOutcome":{"schemaVersion":1,"status":"timed_out","verified":true}}'
        where user_id=? and client_attempt_id=?
        """, studentId, id);
    var advice = read(get(path).header("Authorization", token), 200);
    assertEquals(1, advice.size());
    assertEquals("lesson_timed_out", advice.get(0).path("kind").asText());
    assertEquals(id, advice.get(0).path("attemptId").asText());
    assertEquals("graph-basics", advice.get(0).path("lessonId").asText());
    assertEquals(1, read(get(detail).header("Authorization", token), 200).at("/lessons/0/timedOutStages").asInt(-1));
    assertEquals(0, read(get(path).header("Authorization", outsider), 200).size());
    var now = ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    for (int minutes : List.of(-15, 15)) {
      var deadline = now.plusMinutes(minutes);
      fixtures.update("update assignments set due = ? where id=?", deadline.toLocalDate(), assignment);
      assignments.findById(assignment).orElseThrow().configureDeadline(deadline.toLocalTime());
      assignments.flush();
      assertEquals(minutes < 0 ? 0 : 1, read(get(path).header("Authorization", token), 200).size());
    }
    fixtures.update("update assignments set due = current_date + 2, due_time = null where id=?", assignment);
    fixtures.update("""
        insert into learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, received_at, status)
        values (?, ?, 'graph-basics', ?, current_timestamp - interval '6 hours', current_timestamp + interval '1 minute', 'abandoned')
        """, studentId, UUID.randomUUID().toString(), metadata);
    assertEquals(0, read(get(path).header("Authorization", token), 200).size());

    var proof = graphProof(assignment, token);
    submitGraph(proof, token).andExpect(status().isOk());
    submitGraph(proof, token).andExpect(status().isOk());
    assertEquals(0, read(get(path).header("Authorization", token), 200).size());
    fixtures.update("""
        insert into completion_records(id, user_id, lesson_id, stage, assignment_id, completed_at, award_recorded, progress_recorded)
        values (?, ?, 'bubble', 1, ?, current_timestamp, true, false)
        """, UUID.randomUUID().toString(), studentId, assignment);
    var praise = read(get(path).header("Authorization", token), 200);
    assertEquals(1, praise.size());
    assertEquals("assignment_completed", praise.get(0).path("kind").asText());
    assertEquals(assignment, praise.get(0).path("assignmentId").asText());
    assertEquals(cid, praise.get(0).path("classroomId").asText());
    fixtures.update("update assignments set archived_at = current_timestamp where id=?", assignment);
    assertEquals(0, read(get(path).header("Authorization", token), 200).size());
  }

  @ParameterizedTest
  @ValueSource(strings = {"bubble", "graph-basics"})
  void bellShowsLatestVerifiedMapResultWithoutConfusingItWithAnAssignment(String lesson) throws Exception {
    String email = "bell-map@example.test";
    String token = register(email);
    String user = idOf(email);
    var issue = "bubble".equals(lesson) ? post("/api/game/me/bubble-challenges").param("difficulty", "easy")
        : post("/api/game/me/graph-challenges").param("lessonId", lesson).param("client", "web").param("level", "0");
    var issued = read(issue.header("Authorization", token), 201);
    String id = issued.path("clientAttemptId").asText();
    String meta = json.writeValueAsString(Map.of("source", "map", "mode", "play", "serverChallengeId", id));
    // A late upload from a device set a day ahead must not hide a newer server-issued board.
    String older = UUID.randomUUID().toString();
    fixtures.update("""
        insert into game_challenges(id,user_id,lesson_id,difficulty,input_json,issued_at)
        values (?,?,?,'easy','{}',current_timestamp - interval '1 hour')
        """, older, user, lesson);
    fixtures.update("""
        insert into learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,status)
        values (?,?,?, ?,current_timestamp + interval '1 day', current_timestamp + interval '1 second','abandoned')
        """, user, older, lesson, json.writeValueAsString(Map.of("source", "map", "mode", "play")));
    fixtures.update("""
        insert into learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, status, event_count)
        values (?, ?, ?, ?, current_timestamp, 'completed', 1)
        """, user, id, lesson, meta);
    fixtures.update("""
        insert into learning_interactions(user_id, client_attempt_id, sequence_no, event_id, kind, occurred_at, raw_event, evaluation)
        values (?, ?, 1, ?, 'completed', current_timestamp, '{}',
          '{"attemptOutcome":{"schemaVersion":1,"verified":true,"status":"completed"}}')
        """, user, id, UUID.randomUUID().toString());
    String path = "/api/learner/game-notifications";
    var result = read(get(path).header("Authorization", token), 200);
    assertEquals(1, result.size());
    assertEquals("map_completed", result.get(0).path("kind").asText());
    assertEquals(id, result.get(0).path("attemptId").asText());
    assertEquals(lesson, result.get(0).path("lessonId").asText());
    assertEquals(0, result.get(0).path("level").asInt(-1));
    assertFalse(result.get(0).hasNonNull("assignmentId"));
    fixtures.update("""
        insert into learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, received_at, status)
        values (?, ?, ?, ?, current_timestamp - interval '6 hours', current_timestamp + interval '1 minute', 'abandoned')
        """, user, UUID.randomUUID().toString(), lesson, meta);
    assertEquals(0, read(get(path).header("Authorization", token), 200).size());
  }

  private String register(String email) throws Exception {
    return "Bearer " + read(payload(post("/api/game/auth/register"), Map.of("email", email, "fullName", "Archive learner",
        "password", "Learner@Test123")), 201).path("token").asText();
  }

  private MockHttpSession login(String email) throws Exception {
    String password = email.startsWith("admin@") ? "Admin@Test123" : "Instructor@Test123";
    return (MockHttpSession) mvc.perform(payload(post("/api/auth/login"), Map.of("email", email, "password", password)).with(csrf()))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
  }

  private Map<String, Object> classBody(String name) {
    return Map.of("name", name, "description", "", "level", "basic");
  }

  private Map<String, Object> challengeBody(String cid, String title) {
    return Map.of("classId", cid, "title", title, "description", "", "status", "Active",
        "due", LocalDate.now().plusDays(2), "lessonIds", List.of("graph-basics"));
  }

  private Map<String, Object> quizBody(String cid, String title, String uid) {
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "", "points", 5);
    return Map.of("classId", cid, "title", title, "description", "", "status", "Published",
        "due", LocalDate.now().plusDays(2), "questions", List.of(question), "materialIds", List.of(), "recipientUserIds", List.of(uid));
  }

  private Map<String, Object> quizClaim() {
    return Map.of("clientAttemptId", UUID.randomUUID(), "answers", List.of(Map.of("questionId", "q", "selectedIndex", 0)));
  }

  private MockHttpServletRequestBuilder quizSubmit(String quiz, Map<String, Object> claim, String token) throws Exception {
    return payload(post("/api/learner/assignments/" + quiz + "/attempts"), claim).header("Authorization", token);
  }

  private MockHttpServletRequestBuilder graphIssue(String assignment, String token) {
    return post("/api/game/me/graph-challenges").param("lessonId", "graph-basics").param("client", "web")
        .param("level", "0").param("assignmentId", assignment).header("Authorization", token);
  }

  private Map<String, Object> graphProof(String assignment, String token) throws Exception {
    return Map.of("clientAttemptId", read(graphIssue(assignment, token), 201).path("clientAttemptId").asText(),
        "lessonId", "graph-basics", "stage", 1, "assignmentId", assignment,
        "actions", List.of(0, 2, 5, 9).stream().map(index -> Map.of("action", "build", "index", index)).toList());
  }

  private ResultActions submitGraph(Map<String, Object> claim, String token) throws Exception {
    return mvc.perform(payload(post("/api/game/me/completions"), claim).header("Authorization", token));
  }

  private ResultActions archive(String path, MockHttpSession session) throws Exception {
    return mvc.perform(delete(path).session(session).with(csrf()));
  }

  private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request, MockHttpSession session, Object body)
      throws Exception {
    return payload(request, body).session(session).with(csrf());
  }

  private MockHttpServletRequestBuilder payload(MockHttpServletRequestBuilder request, Object body) throws Exception {
    return request.contentType("application/json").content(json.writeValueAsString(body));
  }

  private JsonNode read(MockHttpServletRequestBuilder request, int code) throws Exception {
    return json.readTree(mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsString());
  }

  private JsonNode student(JsonNode state, String cid) {
    for (var row : state.path("students")) if (cid.equals(row.path("classId").asText())) return row;
    throw new AssertionError("Missing student in " + cid);
  }

  private String idOf(String email) {
    return fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
  }

  private String archiveTime(String table, String id) {
    return fixtures.scalar("SELECT CAST(archived_at AS text) FROM " + table + " WHERE id=?", String.class, id);
  }
}
