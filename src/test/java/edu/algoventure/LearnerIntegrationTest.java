package edu.algoventure;
import edu.algoventure.service.*;
import edu.algoventure.repository.*;
import edu.algoventure.model.*;
import edu.algoventure.exception.*;
import edu.algoventure.security.*;
import edu.algoventure.integration.*;


import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class LearnerIntegrationTest {
  @Autowired PersistenceFixture fixtures;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PortalService store;
  @Autowired GameChallengeRepository challenges;
  long nextGameId = 100;

  JsonNode postJson(String path, MockHttpSession session, Object body) throws Exception {
    var request=post(path).with(csrf()).contentType("application/json").content(json.writeValueAsString(body));
    if(session!=null)request.session(session);
    return json.readTree(mvc.perform(request).andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString());
  }
  MockHttpSession login(String email,String password) throws Exception {
    return (MockHttpSession)mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password",password))))
      .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
  }
  String learner(String email) throws Exception {
    var admin=login("admin@algoventure.edu","Admin@Test123");
    postJson("/api/admin/users",admin,Map.of("email",email,"name","Student","password","Learner@Test123","role","learner","status","Active"));
    var login = json.readTree(mvc.perform(post("/api/game/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","Learner@Test123")))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    return "Bearer " + login.path("token").asText();
  }
  JsonNode postJson(String path,String bearer,Object body) throws Exception {
    return json.readTree(mvc.perform(post(path).header("Authorization",bearer).contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString());
  }
  JsonNode getJson(String path,String bearer) throws Exception {
    return json.readTree(mvc.perform(get(path).header("Authorization",bearer)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }
  JsonNode getJson(String path, MockHttpSession session) throws Exception {
    return json.readTree(mvc.perform(get(path).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }

  @Test void instructorPreviewIsOwnerOnlyReadOnlyAndPreservesAssignmentConfiguration() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var admin = login("admin@algoventure.edu", "Admin@Test123");
    String learnerToken = learner("preview-student@example.test");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Preview class", "description", "", "level", "basic"));
    String classId = classroom.path("id").asText();
    var assignment = postJson("/api/instructor/assignments", teacher, Map.of(
        "classId", classId, "title", "Preview sort", "description", "", "status", "Draft",
        "lessonIds", List.of("bubble", "selection", "merge", "stack-push"), "due", "2099-12-01",
        "lessonConfigs", Map.of(
            "bubble", Map.of("input", List.of(8, 3, -1, 3, 2), "difficulty", "easy", "timeLimitSeconds", 90),
            "stack-push", Map.of("input", List.of(4, 2), "difficulty", "medium", "timeLimitSeconds", 60))));
    var question = Map.of("id", "q1", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "A is correct", "points", 3);
    var quiz = postJson("/api/instructor/quizzes", teacher, Map.of("classId", classId,
        "title", "Preview quiz", "description", "", "status", "Draft", "questions", List.of(question), "materialIds", List.of()));
    postJson("/api/admin/users", admin, Map.of("email", "preview-other@example.test", "name", "Other teacher",
        "password", "Instructor@Test123", "role", "instructor"));
    String teacherToken = gameToken("instructor@algoventure.edu", "Instructor@Test123");
    String otherToken = gameToken("preview-other@example.test", "Instructor@Test123");
    String adminToken = gameToken("admin@algoventure.edu", "Admin@Test123");
    var tables = List.of("game_challenges", "completion_records", "accepted_attempts", "learning_attempts", "quiz_attempts", "lesson_progress", "enrollments");
    var before = new HashMap<String, Long>();
    for (String table : tables) before.put(table, fixtures.scalar("SELECT COUNT(*) FROM " + table, Long.class));
    String base = "/api/game/instructor-preview";
    assertEquals(classId, getJson(base + "/classes", teacherToken).get(0).path("id").asText());
    assertEquals(2, getJson(base + "/classes/" + classId + "/assignments", teacherToken).size());
    String path = base + "/assignments/" + assignment.path("id").asText();
    var preview = getJson(path, teacherToken);
    assertEquals("2099-12-01T17:00:00Z", preview.at("/assignment/dueAt").asText());
    assertEquals(json.valueToTree(List.of(4, 2)), preview.at("/assignment/lessonConfigs/stack-push/input"));
    assertEquals("medium", preview.at("/assignment/lessonConfigs/stack-push/difficulty").asText());
    assertEquals(60, preview.at("/assignment/lessonConfigs/stack-push/timeLimitSeconds").asInt());
    assertEquals(json.valueToTree(List.of(8, 3, -1, 3, 2)), preview.at("/assignment/lessonConfigs/bubble/input"));
    assertEquals(90, preview.at("/assignment/lessonConfigs/bubble/timeLimitSeconds").asInt());
    assertEquals("easy", preview.at("/assignment/lessonConfigs/bubble/difficulty").asText());
    assertEquals("hard", preview.at("/assignment/lessonConfigs/selection/difficulty").asText());
    assertEquals(10, preview.at("/assignment/lessonConfigs/merge/input").size());
    var quizPreview = getJson(base + "/assignments/" + quiz.path("id").asText(), teacherToken);
    assertEquals(0, quizPreview.at("/assignment/questions/0/correctIndex").asInt(-1));
    assertEquals(3, quizPreview.at("/assignment/questions/0/points").asInt());
    for (String token : List.of(learnerToken, adminToken)) {
      mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
      mvc.perform(get(base + "/classes").header("Authorization", token)).andExpect(status().isForbidden());
    }
    mvc.perform(get(path).header("Authorization", otherToken)).andExpect(status().isNotFound());
    mvc.perform(get(base + "/classes/" + classId + "/assignments").header("Authorization", otherToken)).andExpect(status().isNotFound());
    mvc.perform(get(base + "/assignments/" + quiz.path("id").asText()).header("Authorization", otherToken)).andExpect(status().isNotFound());
    mvc.perform(post("/api/learner/assignments/" + quiz.path("id").asText() + "/attempts")
        .header("Authorization", teacherToken).contentType("application/json")
        .content("{\"clientAttemptId\":\"" + UUID.randomUUID() + "\",\"answers\":[]}"))
        .andExpect(status().isForbidden());
    for (String table : tables) assertEquals(before.get(table), fixtures.scalar("SELECT COUNT(*) FROM " + table, Long.class), table);
  }

  private String gameToken(String email, String password) throws Exception {
    return "Bearer " + postJson("/api/game/auth/login", (MockHttpSession)null,
        Map.of("email", email, "password", password)).path("token").asText();
  }

  @Test void reusableTemplateLocksAndDeliveryOnlyCountsForSelectedStudentsAndAssignment() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    String templatePath = "/api/instructor/assignment-templates";
    var contents = Map.of("title", "Matrix practice", "description", "", "algorithmIds", List.of("matrix-transpose"));
    var template = postJson(templatePath, teacher, contents);
    String assignmentTemplateId = template.path("id").asText();
    assertFalse(template.path("locked").asBoolean());

    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Selected recipients", "description", "", "level", "basic"));
    String classroomId = classroom.path("id").asText();
    String selected = learner("selected-assignment@example.test");
    String excluded = learner("excluded-assignment@example.test");
    for (String token : List.of(selected, excluded)) {
      postJson("/api/learner/classes/join", token, Map.of("code", classroom.path("inviteCode").asText()));
    }
    String selectedUserId = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, "selected-assignment@example.test");
    var delivery = Map.of("assignmentTemplateId", assignmentTemplateId, "recipientUserIds", List.of(selectedUserId),
        "due", "2099-12-01", "deliveryRequestId", UUID.randomUUID());
    String deliveryPath = "/api/instructor/classes/" + classroomId + "/assignment-deliveries";
    var assignment = postJson(deliveryPath, teacher, delivery);
    String assignmentId = assignment.path("id").asText();
    assertEquals(1, assignment.path("recipientCount").asInt());
    assertEquals(assignmentId, postJson(deliveryPath, teacher, delivery).path("id").asText());
    mvc.perform(put(templatePath + "/" + assignmentTemplateId).session(teacher).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(contents))).andExpect(status().isConflict());
    var duplicate = postJson(templatePath + "/" + assignmentTemplateId + "/duplicate", teacher, Map.of());
    assertFalse(duplicate.path("locked").asBoolean());
    assertNotEquals(assignmentTemplateId, duplicate.path("id").asText());
    assertEquals(template.path("algorithmIds"), duplicate.path("algorithmIds"));

    var otherClassroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Template reuse", "description", "", "level", "basic"));
    postJson("/api/learner/classes/join", selected, Map.of("code", otherClassroom.path("inviteCode").asText()));
    String otherDeliveryPath = "/api/instructor/classes/" + otherClassroom.path("id").asText() + "/assignment-deliveries";
    var otherAssignment = postJson(otherDeliveryPath, teacher, Map.of("assignmentTemplateId", assignmentTemplateId,
        "recipientUserIds", List.of(selectedUserId), "due", "2099-12-05", "deliveryRequestId", UUID.randomUUID()));
    assertNotEquals(assignmentId, otherAssignment.path("id").asText());
    assertEquals(assignmentTemplateId, otherAssignment.path("assignmentTemplateId").asText());

    String assignmentList = "/api/learner/classes/" + classroomId + "/assignments";
    assertEquals(assignmentId, getJson(assignmentList, selected).get(0).path("id").asText());
    assertTrue(getJson(assignmentList, excluded).isEmpty());
    mvc.perform(get("/api/learner/assignments/" + assignmentId).header("Authorization", excluded))
        .andExpect(status().isNotFound());
    var completion = Map.of("clientAttemptId", UUID.randomUUID(), "lessonId", "matrix-transpose", "stage", 1, "assignmentId", assignmentId);
    mvc.perform(post("/api/game/me/completions").header("Authorization", excluded)
        .contentType("application/json").content(json.writeValueAsString(completion))).andExpect(status().isNotFound());
    uploadMatrix(selected, (UUID) completion.get("clientAttemptId"), "matrix-transpose", assignmentId,
        matrixLog("matrix-transpose"));
    var mapState = postJson("/api/game/me/completions", selected, completion);
    assertFalse(mapState.path("completed").has("matrix-transpose"));
    assertTrue(mapState.path("profile").path("history").isEmpty());
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM learner_activity_days WHERE user_id=?", Integer.class, selectedUserId));
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM lesson_progress WHERE user_id=?", Integer.class, selectedUserId));
    assertEquals("matrix-transpose", getJson("/api/learner/assignments/" + assignmentId, selected)
        .path("completedLessonIds").get(0).asText());
    assertTrue(getJson("/api/learner/assignments/" + otherAssignment.path("id").asText(), selected)
        .path("completedLessonIds").isEmpty());
    var students = getJson("/api/instructor/state", teacher).path("students");
    for (var student : students) {
      if (!classroomId.equals(student.path("classId").asText())) continue;
      assertEquals(selectedUserId.equals(student.path("userId").asText()) ? 1 : 0, student.path("assignedLessons").asInt());
    }
  }
  @Test void matrixAssignmentsFollowTheMapOrderAndUpdateInstructorProgress() throws Exception {
    var ids = List.of("matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs");
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Matrix Classroom", "description", "", "topicId", "matrix", "level", "basic"));
    String classId = classroom.path("id").asText();
    String learnerEmail = "matrix-student@example.test";
    String student = learner(learnerEmail);
    String outsider = learner("matrix-outsider@example.test");
    postJson("/api/learner/classes/join", student, Map.of("code", classroom.path("inviteCode").asText()));
    var assignment = postJson("/api/instructor/assignments", teacher,
        Map.of("classId", classId, "title", "Matrix practice", "description", "", "status", "Active",
            "due", "2099-12-01", "lessonIds", ids));
    String assignmentId = assignment.path("id").asText();
    String detailPath = "/api/learner/assignments/" + assignmentId;
    assertEquals(json.valueToTree(ids), getJson(detailPath, student).path("lessonIds"));

    String completePath = "/api/game/me/completions";
    UUID firstId = UUID.randomUUID();
    var first = Map.of("clientAttemptId", firstId, "lessonId", "matrix", "stage", 1, "assignmentId", assignmentId);
    mvc.perform(post(completePath).header("Authorization", outsider).contentType("application/json")
        .content(json.writeValueAsString(first))).andExpect(status().isNotFound());
    mvc.perform(post(completePath).header("Authorization", student).contentType("application/json")
        .content(json.writeValueAsString(Map.of("clientAttemptId", UUID.randomUUID(), "lessonId", "matrix-transpose",
            "stage", 1)))).andExpect(status().isBadRequest());

    var state = getJson("/api/game/me/state", student);
    var rules = state.path("lessonRules");
    var rule = StreamSupport.stream(rules.spliterator(), false)
        .filter(value -> value.path("id").asText().equals("matrix-dfs")).findFirst().orElseThrow();
    assertEquals(json.valueToTree(ids.subList(0, 4)), rule.path("prerequisites"));

    completion(student, first).andExpect(status().isBadRequest());
    var outOfOrder = matrixLog("matrix");
    Collections.swap(outOfOrder, 1, 2);
    matrixUpload(student, UUID.randomUUID(), "matrix", assignmentId, outOfOrder).andExpect(status().isBadRequest());
    var invalid = matrixLog("matrix");
    invalid.get(1).put("index", 1);
    invalid.get(1).put("clientOutcome", "accepted");
    UUID invalidId = UUID.randomUUID();
    uploadMatrix(student, invalidId, "matrix", assignmentId, invalid);
    completion(student, Map.of("clientAttemptId", invalidId, "lessonId", "matrix",
        "stage", 1, "assignmentId", assignmentId)).andExpect(status().isBadRequest());
    var skipped = matrixLog("matrix");
    skipped.subList(1, 4).clear();
    for (int index = 0; index < skipped.size(); index++) skipped.get(index).put("sequence", index + 1);
    UUID skippedId = UUID.randomUUID();
    uploadMatrix(student, skippedId, "matrix", assignmentId, skipped);
    completion(student, Map.of("clientAttemptId", skippedId, "lessonId", "matrix",
        "stage", 1, "assignmentId", assignmentId)).andExpect(status().isBadRequest());
    assertTrue(getJson(detailPath, student).path("completedLessonIds").isEmpty());

    var valid = matrixLog("matrix");
    uploadMatrix(student, firstId, "matrix", assignmentId, valid);
    completion(student, Map.of("clientAttemptId", firstId, "lessonId", "matrix-transpose",
        "stage", 1, "assignmentId", assignmentId)).andExpect(status().isBadRequest());
    completion(student, Map.of("clientAttemptId", firstId, "lessonId", "matrix",
        "stage", 2, "assignmentId", assignmentId)).andExpect(status().isBadRequest());
    completion(student, Map.of("clientAttemptId", firstId, "lessonId", "matrix",
        "stage", 1)).andExpect(status().isBadRequest());
    completion(outsider, Map.of("clientAttemptId", firstId, "lessonId", "matrix",
        "stage", 1)).andExpect(status().isBadRequest());
    valid.get(1).put("index", 4);
    matrixUpload(student, firstId, "matrix", assignmentId, valid).andExpect(status().isConflict());
    postJson(completePath, student, first);
    postJson(completePath, student, first);
    assertEquals(1, getJson(detailPath, student).path("completedLessonIds").size());
    for (String id : ids.subList(1, ids.size())) {
      UUID attempt = UUID.randomUUID();
      uploadMatrix(student, attempt, id, assignmentId, matrixLog(id));
      postJson(completePath, student, Map.of("clientAttemptId", attempt, "lessonId", id,
          "stage", 1, "assignmentId", assignmentId));
    }
    assertEquals(5, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE assignment_id=?", Integer.class, assignmentId));

    var completed = getJson(detailPath, student).path("completedLessonIds");
    Set<String> completedIds = new HashSet<>();
    completed.forEach(item -> completedIds.add(item.asText()));
    assertEquals(Set.copyOf(ids), completedIds);
    var instructor = getJson("/api/instructor/state", teacher);
    var row = StreamSupport.stream(instructor.path("students").spliterator(), false)
        .filter(item -> item.path("email").asText().equals(learnerEmail)).findFirst().orElseThrow();
    assertEquals(5, row.path("completedLessons").asInt());
    assertEquals(5, row.path("assignedLessons").asInt());
    assertEquals(100, row.path("progressPercent").asInt());
  }

  @Test void publishedLessonsAreRecheckedWhenDeliveringAnExistingTemplate() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Publication check", "description", "", "level", "basic"));
    String email = "publication-check@example.test";
    postJson("/api/learner/classes/join", learner(email), Map.of("code", classroom.path("inviteCode").asText()));
    String uid = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
    String template = postJson("/api/instructor/assignment-templates", teacher,
        Map.of("title", "Two lessons", "description", "", "algorithmIds", List.of("matrix", "selection"))).path("id").asText();
    var path = "/api/instructor/classes/" + classroom.path("id").asText() + "/assignment-deliveries";
    var payload = new HashMap<String, Object>(Map.of("assignmentTemplateId", template,
        "recipientUserIds", List.of(uid), "due", "2099-12-01", "deliveryRequestId", UUID.randomUUID()));
    String original = postJson(path, teacher, payload).path("id").asText();
    fixtures.update("UPDATE algorithms SET status='Retired' WHERE id='matrix'");
    assertEquals(original, postJson(path, teacher, payload).path("id").asText());
    payload.put("deliveryRequestId", UUID.randomUUID());
    var retired = deliveryFailure(path, teacher, payload);
    assertTrue(retired.contains("matrix"));
    assertFalse(retired.contains("selection"));
    fixtures.update("UPDATE algorithms SET status='Draft' WHERE id='selection'");
    var both = deliveryFailure(path, teacher, payload);
    assertTrue(both.contains("matrix") && both.contains("selection"));
    assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM assignments WHERE assignment_template_id=?", Integer.class, template));
    assertEquals(2, fixtures.scalar("SELECT COUNT(*) FROM assignment_template_algorithms WHERE assignment_template_id=?", Integer.class, template));
  }

  @Test void sortAndCollectionUseTheIssuedTimerForNewCompletionsAndKeepAcceptedRetries() throws Exception {
    String email = "timed-delivery@example.test";
    String token = learner(email);
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Timed assignment", "description", "", "level", "basic"));
    postJson("/api/learner/classes/join", token, Map.of("code", classroom.path("inviteCode").asText()));
    var config = Map.of("input", List.of(2, 1), "timeLimitSeconds", 30, "difficulty", "easy");
    String assignment = postJson("/api/instructor/assignments", teacher,
        Map.of("classId", classroom.path("id").asText(), "title", "Two timed lessons", "description", "",
            "status", "Active", "due", "2099-12-01", "lessonIds", List.of("selection", "stack-push"),
            "lessonConfigs", Map.of("selection", config, "stack-push", config))).path("id").asText();
    for (String lesson : List.of("selection", "stack-push")) {
      boolean sort = "selection".equals(lesson);
      String issuePath = "/api/game/me/" + (sort ? "sort" : "collection") + "-challenges";
      String old = issueTimed(token, issuePath, assignment, lesson);
      var row = challenges.findById(old).orElseThrow();
      Instant limit = row.getIssuedAt().plusSeconds(30);
      assertTrue(row.acceptsSubmissionAt(limit.minusNanos(1)));
      assertTrue(row.acceptsSubmissionAt(limit));
      assertFalse(row.acceptsSubmissionAt(limit.plusNanos(1)));
      var actions = sort ? List.of(Map.of("action", "select", "index", 1)) :
          List.of(Map.of("action", "push", "index", 0), Map.of("action", "push", "index", 1));
      var body = new HashMap<String, Object>(Map.of("clientAttemptId", old, "lessonId", lesson,
          "stage", 1, "assignmentId", assignment, "actions", actions));
      fixtures.update("UPDATE game_challenges SET issued_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", old);
      var late = completion(token, body).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
      assertTrue(late.contains("hết hạn"));
      body.put("issuedAt", Instant.now());
      body.put("timeLimitSeconds", 3600);
      completion(token, body).andExpect(status().isBadRequest());
      body.remove("issuedAt");
      body.remove("timeLimitSeconds");
      String fresh = issueTimed(token, issuePath, assignment, lesson);
      assertNotEquals(old, fresh);
      completion(token, body).andExpect(status().isBadRequest());
      fixtures.update("UPDATE algorithms SET config = '{\"timeLimit\":3600}' WHERE id=?", lesson);
      assertEquals(30, challenges.findById(fresh).orElseThrow().getTimeLimitSeconds());
      body.put("clientAttemptId", fresh);
      completion(token, body).andExpect(status().isOk());
      fixtures.update("UPDATE game_challenges SET issued_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", fresh);
      completion(token, body).andExpect(status().isOk());
      assertEquals(0, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE client_attempt_id=?", Integer.class, old));
      assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE client_attempt_id=?", Integer.class, fresh));
    }
    assertEquals(2, fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id=?", Integer.class, assignment));
  }

  private String issueTimed(String token, String path, String assignment, String lesson) throws Exception {
    return json.readTree(mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson)
        .param("assignmentId", assignment)).andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(30))
        .andReturn().getResponse().getContentAsString()).path("clientAttemptId").asText();
  }

  private String deliveryFailure(String path, MockHttpSession teacher, Object payload) throws Exception {
    return mvc.perform(post(path).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
  }

  private ResultActions completion(String token, Object body) throws Exception {
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token)
        .contentType("application/json").content(json.writeValueAsString(body)));
  }

  private void uploadMatrix(String token, UUID id, String lesson, String assignment,
                            List<Map<String, Object>> events) throws Exception {
    matrixUpload(token, id, lesson, assignment, events).andExpect(status().isOk());
  }

  private ResultActions matrixUpload(String token, UUID id, String lesson, String assignment,
                                     List<Map<String, Object>> events) throws Exception {
    var payload = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
        Map.entry("lessonId", lesson), Map.entry("mode", "play"), Map.entry("source", "classroom"),
        Map.entry("assignmentId", assignment), Map.entry("difficulty", "easy"), Map.entry("stage", 1),
        Map.entry("startedAt", events.getFirst().get("occurredAt")), Map.entry("inputSnapshot", events.getFirst().get("inputSnapshot")),
        Map.entry("events", events));
    return mvc.perform(put("/api/game/me/learning-attempts/" + id).header("Authorization", token)
        .param("format", "gameplay-v1").contentType("application/json").content(json.writeValueAsString(payload)));
  }

  private List<Map<String, Object>> matrixLog(String lesson) {
    var events = new ArrayList<Map<String, Object>>();
    var bfs = List.of(List.of(0,1,4,2,8,3,6,9,10,11), List.of(0,1,4,2,8,3,9,12,10,11,14,15),
        List.of(0,1,4,2,8,3,6,12,10,13,11,14,15));
    var dfs = List.of(List.of(0,1,2,3,6,10,11), List.of(0,1,2,3,4,8,9,10,11,15), List.of(0,1,2,3,6,10,11,15));
    var walls = List.of(Set.of(5,7), Set.of(5,6,7,13), Set.of(5,7,9));
    var spiral = List.of(List.of(0,1,2,5,4,3), List.of(0,1,2,5,8,7,6,3,4),
        List.of(0,1,2,3,7,11,10,9,8,4,5,6));
    for (int stage = 1; stage <= 3; stage++) {
      var snapshot = new HashMap<String, Object>(Map.of("stage", stage, "phase", "traverse"));
      List<Integer> selects = List.of(), placements = List.of();
      int rows = stage == 1 ? 2 : 3, columns = stage == 3 ? 4 : 3;
      switch (lesson) {
        case "matrix" -> {
          rows = stage == 3 ? 3 : 2;
          columns = 3;
          if (stage == 1) {
            snapshot.put("phase", "locate");
            snapshot.put("targets", List.of(2,4,0));
            selects = List.of(2,4,0);
          } else if (stage == 2) {
            snapshot.put("phase", "place");
            placements = List.of(1,3,5);
          } else selects = List.of(0,1,2,3,4,5,6,7,8);
        }
        case "matrix-transpose" -> {
          rows = stage == 3 ? 4 : 3;
          columns = stage == 1 ? 2 : 3;
          snapshot.put("phase", "place");
          var transpose = new ArrayList<Integer>();
          for (int card = 0; card < rows * columns; card++) transpose.add(card % rows * columns + card / rows);
          placements = transpose;
        }
        case "matrix-spiral" -> selects = spiral.get(stage - 1);
        case "matrix-bfs", "matrix-dfs" -> {
          rows = stage == 1 ? 3 : 4;
          columns = 4;
          var blocked = walls.get(stage - 1);
          snapshot.put("walls", java.util.stream.IntStream.range(0, rows * columns).mapToObj(blocked::contains).toList());
          selects = ("matrix-bfs".equals(lesson) ? bfs : dfs).get(stage - 1);
        }
        default -> throw new IllegalArgumentException(lesson);
      }
      snapshot.put("rows", rows);
      snapshot.put("columns", columns);
      if (!placements.isEmpty()) snapshot.put("holes", placements);
      events.add(matrixEvent(events.size() + 1, stage == 1 ? "started" : "stage", Map.of("inputSnapshot", snapshot)));
      for (int cell : selects)
        events.add(matrixEvent(events.size() + 1, "action", Map.of("action", "select", "index", cell, "clientOutcome", "rejected")));
      for (int card = 0; card < placements.size(); card++)
        events.add(matrixEvent(events.size() + 1, "action",
            Map.of("action", "place", "index", card, "target", placements.get(card), "clientOutcome", "accepted")));
    }
    events.add(matrixEvent(events.size() + 1, "completed", Map.of()));
    return events;
  }

  private Map<String, Object> matrixEvent(int sequence, String kind, Map<String, Object> fields) {
    var event = new HashMap<String, Object>(Map.of("sequence", sequence, "eventId", UUID.randomUUID(),
        "kind", kind, "elapsedMs", sequence, "occurredAt", Instant.parse("2026-11-16T00:00:00Z")));
    event.putAll(fields);
    return event;
  }

  @Test void staffWithHistoricalEnrollmentsAreExcludedFromLearnerReports() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var admin = login("admin@algoventure.edu", "Admin@Test123");
    long originalEnrollmentCount = getJson("/api/admin/analytics", admin).path("counts").path("enrollments").asLong();
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Learner reports only", "description", "", "level", "basic"));
    String classId = classroom.path("id").asText();
    for (var role : edu.algoventure.enums.UserRole.values()) {
      String email = "reports-" + role.value() + "@example.test";
      String token = learner(email);
      postJson("/api/learner/classes/join", token, Map.of("code", classroom.path("inviteCode").asText()));
      // Preserve old memberships to cover imported data and historical role changes.
      fixtures.update("UPDATE app_users SET role=? WHERE email=?", role.code(), email);
    }
    var students = getJson("/api/instructor/state", teacher).path("students");
    assertEquals(1, students.size());
    assertEquals("reports-learner@example.test", students.get(0).path("email").asText());
    var practice = getJson("/api/instructor/classes/" + classId + "/practice", teacher).path("students");
    assertEquals(1, practice.size());
    var members = getJson("/api/admin/classes/" + classId + "/members", admin);
    assertEquals(1, members.size());
    assertEquals("reports-learner@example.test", members.get(0).path("email").asText());
    assertEquals(originalEnrollmentCount + 1,
        getJson("/api/admin/analytics", admin).path("counts").path("enrollments").asLong());
  }

  @Test void classroomMembershipAndQuizStayIsolatedFromGameProgress() throws Exception {
    var teacher=login("instructor@algoventure.edu","Instructor@Test123");
    var classroom=postJson("/api/instructor/classes",teacher,Map.of("name","Connected Classroom","description","","topicId","sorting","level","basic"));
    String cid=classroom.path("id").asText();
    assertEquals(8,classroom.path("inviteCode").asText().length());
    String studentEmail = "classroom-student@example.test";
    String outsiderEmail = "classroom-outsider@example.test";
    var student=learner(studentEmail);
    var outsider=learner(outsiderEmail);
    mvc.perform(get("/api/learner/classes")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes").session(teacher)).andExpect(status().isUnauthorized());
    postJson("/api/learner/classes/join",student,Map.of("code",classroom.path("inviteCode").asText()));
    assertEquals(cid,getJson("/api/learner/classes",student).get(0).path("id").asText());
    assertTrue(getJson("/api/learner/classes",outsider).isEmpty());
    // Game profile fields are initialized lazily on first game API access (not at login).
    assertNoGameProfiles(studentEmail, outsiderEmail);
    mvc.perform(get("/api/learner/classes").header("Authorization","Bearer expired")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes/"+cid+"/assignments").header("Authorization",outsider)).andExpect(status().isNotFound());
    var q=Map.of("id","q1","prompt","Pick A","options",List.of(Map.of("id","a","text","A"),Map.of("id","b","text","B")),"correctOptionId","a","explanation","A is correct","points",3);
    var quiz=postJson("/api/instructor/quizzes",teacher,Map.of("classId",cid,"title","Classroom Quiz","description","","status","Published","due","2099-12-01","questions",List.of(q),"materialIds",List.of()));
    String qid=quiz.path("id").asText();
    mvc.perform(get("/api/learner/classes/"+cid+"/assignments").header("Authorization",student))
        .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(qid));
    mvc.perform(get("/api/learner/assignments/"+qid).header("Authorization",student)).andExpect(jsonPath("$.questions[0].correctIndex").doesNotExist());
    var submission=Map.of("clientAttemptId",UUID.randomUUID(),"answers",List.of(Map.of("questionId","q1","selectedIndex",0)));
    var result=postJson("/api/learner/assignments/"+qid+"/attempts",student,submission);
    assertEquals(100,result.path("scorePercent").asInt());
    assertEquals(result,postJson("/api/learner/assignments/"+qid+"/attempts",student,submission));
    assertEquals(1,getJson("/api/learner/assignments/"+qid+"/attempts",student).size());
    mvc.perform(delete("/api/learner/classes/"+cid).header("Authorization",student).with(csrf())).andExpect(status().isNoContent());
    assertTrue(getJson("/api/learner/classes",student).isEmpty());
    mvc.perform(get("/api/learner/assignments/"+qid).header("Authorization",student)).andExpect(status().isNotFound());
    postJson("/api/learner/classes/join",student,Map.of("code",classroom.path("inviteCode").asText()));
    assertEquals(1,getJson("/api/learner/assignments/"+qid+"/attempts",student).size());
    assertNoGameProfiles(studentEmail, outsiderEmail);
    assertEquals(0, fixtures.scalar("""
        SELECT COUNT(*) FROM completion_records completion
        JOIN app_users account ON account.id = completion.user_id
        WHERE account.email IN (?, ?) AND completion.award_recorded
        """, Integer.class, studentEmail, outsiderEmail));
  }

  private void assertNoGameProfiles(String studentEmail, String outsiderEmail) {
    assertEquals(0, fixtures.scalar("SELECT COUNT(*) FROM app_users WHERE email IN (?, ?) AND game_id IS NOT NULL",
        Integer.class, studentEmail, outsiderEmail));
  }
}
