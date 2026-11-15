package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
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

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassroomArchiveIntegrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PersistenceFixture fixtures;
  @Autowired DataSource dataSource;

  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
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
    } finally {
      database.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test void adminManagesClassAndTransferImmediatelyChangesInstructorAuthority() throws Exception {
    var admin = login("admin@algoventure.edu");
    var firstOwner = login("instructor@algoventure.edu");
    String secondEmail = "archive-second-instructor@example.test";
    String secondId = staff(admin, secondEmail, "instructor", "Active");
    var secondOwner = login(secondEmail);
    String suspended = staff(admin, "archive-suspended-instructor@example.test", "instructor", "Suspended");
    String learner = staff(admin, "archive-invalid-owner@example.test", "learner", "Active");
    String firstId = idOf("instructor@algoventure.edu");

    var original = classBody("Archive admin class", firstId);
    mvc.perform(write(post("/api/admin/classes"), firstOwner, original)).andExpect(status().isForbidden());
    for (String invalid : List.of(suspended, learner)) {
      mvc.perform(write(post("/api/admin/classes"), admin, classBody("Bad owner", invalid)))
          .andExpect(status().isBadRequest());
    }
    JsonNode classroom = read(write(post("/api/admin/classes"), admin, original), 201);
    String id = classroom.path("id").asText();
    String code = classroom.path("inviteCode").asText();
    String path = "/api/admin/classes/" + id;
    mvc.perform(write(put(path), firstOwner, original)).andExpect(status().isForbidden());

    String assignment = read(write(post("/api/instructor/assignments"), firstOwner, challengeBody(id)), 201)
        .path("id").asText();
    var updated = read(write(put(path), admin, classBody("Transferred classroom", secondId)), 200);
    assertEquals(secondId, updated.path("instructorId").asText());
    assertEquals("Transferred classroom", updated.path("name").asText());
    assertEquals(code, updated.path("inviteCode").asText());
    assertEquals(classroom.path("createdAt"), updated.path("createdAt"));
    mvc.perform(write(put("/api/instructor/classes/" + id), firstOwner, original)).andExpect(status().isNotFound());
    archive("/api/instructor/classes/" + id, firstOwner).andExpect(status().isNotFound());
    archive("/api/instructor/assignments/" + assignment, firstOwner).andExpect(status().isNotFound());
    archive("/api/instructor/assignments/" + assignment, secondOwner).andExpect(status().isNoContent());
    archive(path, secondOwner).andExpect(status().isForbidden());
    archive(path, admin).andExpect(status().isNoContent());
    String archived = archiveTime("classrooms", id);
    archive(path, admin).andExpect(status().isNoContent());
    assertEquals(archived, archiveTime("classrooms", id));
    mvc.perform(write(put(path), admin, classBody("Transferred classroom", secondId))).andExpect(status().isConflict());
    var replacement = read(write(post("/api/admin/classes"), admin, classBody("Transferred classroom", secondId)), 201);
    assertNotEquals(id, replacement.path("id").asText());
    assertNotEquals(code, replacement.path("inviteCode").asText());
    assertEquals(2, fixtures.scalar("SELECT count(*) FROM classrooms WHERE instructor_id=? AND name_key=?",
        Integer.class, secondId, "transferred classroom"));
    mvc.perform(write(post("/api/admin/classes"), admin, classBody(" TRANSFERRED Classroom ", secondId)))
        .andExpect(status().isConflict());
  }

  @Test void archivedAssignmentsAndClassPreserveResultsAndStopNewWrites() throws Exception {
    var owner = login("instructor@algoventure.edu");
    var admin = login("admin@algoventure.edu");
    var classroom = read(write(post("/api/instructor/classes"), owner,
        classBody("Archive history class", idOf("instructor@algoventure.edu"))), 201);
    String cid = classroom.path("id").asText();
    String code = classroom.path("inviteCode").asText();
    String learner = register("archive-history@example.test");
    String outsider = register("archive-outsider@example.test");
    String uid = idOf("archive-history@example.test");
    String outsiderId = idOf("archive-outsider@example.test");
    read(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", learner), 201);

    String challenge = read(write(post("/api/instructor/assignments"), owner, challengeBody(cid)), 201).path("id").asText();
    String quiz = read(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "History quiz")), 201).path("id").asText();
    String secondQuiz = read(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "Open until archive")), 201).path("id").asText();
    var accepted = graphProof(challenge, learner);
    var pending = graphProof(challenge, learner);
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
    archive(challengeDelete, owner).andExpect(status().isNoContent());
    String challengeAt = archiveTime("assignments", challenge);
    archive(challengeDelete, owner).andExpect(status().isNoContent());
    assertEquals(challengeAt, archiveTime("assignments", challenge));
    archive("/api/instructor/assignments/" + quiz, owner).andExpect(status().isNoContent());
    submitGraph(pending, learner).andExpect(status().isConflict());
    submitGraph(accepted, learner).andExpect(status().isOk());
    mvc.perform(graphIssue(challenge, learner)).andExpect(status().isConflict());
    mvc.perform(quizSubmit(quiz, quizClaim(), learner)).andExpect(status().isConflict());
    assertEquals(quizResult, read(quizSubmit(quiz, quizClaim, learner), 201));
    assertEquals(1, read(get("/api/learner/classes/" + cid + "/assignments").header("Authorization", learner), 200).size());

    String openChallenge = read(write(post("/api/instructor/assignments"), owner, challengeBody(cid)), 201)
        .path("id").asText();
    var openProof = graphProof(openChallenge, learner);
    var gameAccess = get("/api/game/me/assignment-lesson-access").header("Authorization", learner)
        .param("assignmentId", openChallenge).param("lessonId", "graph-basics");
    mvc.perform(gameAccess).andExpect(status().isNoContent());
    archive("/api/admin/classes/" + cid, admin).andExpect(status().isNoContent());
    mvc.perform(gameAccess).andExpect(status().isConflict());
    String classPath = "/api/instructor/classes/" + cid;
    archive(classPath, owner).andExpect(status().isNoContent());
    assertNotNull(archiveTime("classrooms", cid));
    assertNull(archiveTime("assignments", openChallenge));
    mvc.perform(payload(post("/api/learner/classes/join"), Map.of("code", code)).header("Authorization", outsider))
        .andExpect(status().isConflict());
    mvc.perform(delete("/api/learner/classes/" + cid).header("Authorization", learner))
        .andExpect(status().isConflict());
    mvc.perform(write(post("/api/admin/classes/" + cid + "/members"), admin, Map.of("userId", outsiderId)))
        .andExpect(status().isConflict());
    mvc.perform(delete("/api/admin/classes/" + cid + "/members/" + uid).session(admin).with(csrf()))
        .andExpect(status().isConflict());
    mvc.perform(write(post("/api/instructor/assignments"), owner, challengeBody(cid))).andExpect(status().isConflict());
    mvc.perform(write(post("/api/instructor/quizzes"), owner, quizBody(cid, "Cannot publish"))).andExpect(status().isConflict());
    submitGraph(openProof, learner).andExpect(status().isConflict());
    mvc.perform(quizSubmit(secondQuiz, quizClaim(), learner)).andExpect(status().isConflict());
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
  }

  private String register(String email) throws Exception {
    return "Bearer " + read(payload(post("/api/game/auth/register"), Map.of("email", email, "fullName", "Archive learner",
        "password", "Learner@Test123")), 201).path("token").asText();
  }

  private String staff(MockHttpSession admin, String email, String role, String status) throws Exception {
    return read(write(post("/api/admin/users"), admin, Map.of("email", email, "name", "Archive fixture",
        "password", "Instructor@Test123", "role", role, "status", status)), 201).path("id").asText();
  }

  private MockHttpSession login(String email) throws Exception {
    String password = email.startsWith("admin@") ? "Admin@Test123" : "Instructor@Test123";
    return (MockHttpSession) mvc.perform(payload(post("/api/auth/login"), Map.of("email", email, "password", password)).with(csrf()))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
  }

  private Map<String, Object> classBody(String name, String instructor) {
    return Map.of("name", name, "instructorId", instructor, "description", "", "topicId", "graphs", "level", "basic");
  }

  private Map<String, Object> challengeBody(String cid) {
    return Map.of("classId", cid, "title", "Graph challenge", "description", "", "status", "Active",
        "due", LocalDate.now().plusDays(2), "lessonIds", List.of("graph-basics"));
  }

  private Map<String, Object> quizBody(String cid, String title) {
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "", "points", 5);
    return Map.of("classId", cid, "title", title, "description", "", "status", "Published",
        "due", LocalDate.now().plusDays(2), "questions", List.of(question), "materialIds", List.of());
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
