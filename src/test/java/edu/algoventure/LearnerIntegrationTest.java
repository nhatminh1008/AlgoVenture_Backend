package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayActionRequest;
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
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

@Import({PersistenceFixture.class, ClassroomDeviceFixture.class})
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

  @Autowired jakarta.persistence.EntityManager entityManager;

  private Map<String,Object> quizAnswer(String attemptPath, String token, String question, String option) throws Exception {
    var session = postJson(attemptPath.replace("/attempts", "/start"), token, Map.of("deviceId","test-device"));
    return Map.of("clientAttemptId", session.path("clientAttemptId").asText(), "deviceId","test-device", "revision",1,
        "answers", List.of(Map.of("questionId", question, "selectedOptionIds", List.of(option))));
  }

  private void allowReturn(MockHttpSession teacher, String cid, String uid) throws Exception {
    mvc.perform(post("/api/instructor/classes/{cid}/members/{uid}/allow-return", cid, uid)
        .session(teacher).with(csrf())).andExpect(status().isNoContent());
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
        "lessonIds", List.of("bubble", "selection", "merge", "stack-push", "queue-mixed"), "due", "2099-12-01",
        "lessonConfigs", Map.of(
            "bubble", Map.of("input", List.of(8, 3, -1, 3, 2), "difficulty", "easy", "timeLimitSeconds", 90),
            "stack-push", Map.of("input", List.of(4, 2), "difficulty", "medium", "timeLimitSeconds", 60),
            "queue-mixed", Map.of("difficulty", "medium", "timeLimitSeconds", 90))));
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
    assertFalse(preview.at("/assignment/lessonConfigs/stack-push").hasNonNull("difficulty"));
    assertEquals(60, preview.at("/assignment/lessonConfigs/stack-push/timeLimitSeconds").asInt());
    assertEquals("medium", preview.at("/assignment/lessonConfigs/queue-mixed/difficulty").asText());
    assertEquals(6, preview.at("/assignment/lessonConfigs/queue-mixed/input").size());
    assertEquals(90, preview.at("/assignment/lessonConfigs/queue-mixed/timeLimitSeconds").asInt());
    assertEquals(json.valueToTree(List.of(8, 3, -1, 3, 2)), preview.at("/assignment/lessonConfigs/bubble/input"));
    assertEquals(90, preview.at("/assignment/lessonConfigs/bubble/timeLimitSeconds").asInt());
    assertFalse(preview.at("/assignment/lessonConfigs/bubble").hasNonNull("difficulty"));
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
      postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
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
    assertEquals("Matrix practice (bản sao)", duplicate.path("title").asText());
    assertNotEquals(assignmentTemplateId, duplicate.path("id").asText());
    assertEquals(template.path("algorithmIds"), duplicate.path("algorithmIds"));
    String duplicateId = duplicate.path("id").asText();
    String duplicatePath = templatePath + "/" + duplicateId;
    mvc.perform(delete(duplicatePath).session(teacher).with(csrf())).andExpect(status().isNoContent());
    mvc.perform(get(templatePath).session(teacher)).andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')]", duplicateId).isEmpty());
    mvc.perform(put(duplicatePath).session(teacher).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(contents))).andExpect(status().isNotFound());
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("assignmentTemplateId", duplicateId, "recipientUserIds", List.of(selectedUserId),
            "due", "2099-12-01", "deliveryRequestId", UUID.randomUUID())))).andExpect(status().isNotFound());

    var otherClassroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Template reuse", "description", "", "level", "basic"));
    postJson("/api/learner/classes/join", selected, Map.of("code", issueJoinCode(mvc, json, teacher, otherClassroom.path("id").asText())));
    String otherDeliveryPath = "/api/instructor/classes/" + otherClassroom.path("id").asText() + "/assignment-deliveries";
    var otherDelivery = Map.of("assignmentTemplateId", assignmentTemplateId,
        "recipientUserIds", List.of(selectedUserId), "due", "2099-12-05", "deliveryRequestId", UUID.randomUUID());
    var otherAssignment = postJson(otherDeliveryPath, teacher, otherDelivery);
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
    var issued = issuedMatrix(selected, "matrix-transpose", assignmentId);
    uploadMatrix(selected, issued);
    var mapState = postJson("/api/game/me/completions", selected, issued.completion());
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

    String excludedUserId = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, "excluded-assignment@example.test");
    var overlapping = Map.of("assignmentTemplateId", assignmentTemplateId,
        "recipientUserIds", List.of(selectedUserId, excludedUserId), "due", "2099-12-05", "deliveryRequestId", UUID.randomUUID());
    fixtures.update("UPDATE assignments SET due = DATE '2000-01-01' WHERE id = ?", assignmentId);
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(overlapping))).andExpect(status().isCreated());
    mvc.perform(post("/api/instructor/assignments/" + assignmentId + "/close").session(teacher).with(csrf())
        .contentType("application/json").content("{\"reason\":\"Finished\"}"))
        .andExpect(status().isNoContent());
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(overlapping))).andExpect(status().isCreated());
    String recipientsPath = deliveryPath + "/" + assignmentTemplateId + "/recipients";
    assertTrue(getJson(recipientsPath, teacher).isEmpty());
    var supplemental = postJson(deliveryPath, teacher, Map.of("assignmentTemplateId", assignmentTemplateId,
        "recipientUserIds", List.of(excludedUserId), "due", "2099-12-05", "deliveryRequestId", UUID.randomUUID()));
    assertTrue(getJson(assignmentList, excluded).toString().contains(supplemental.path("id").asText()));
    assertEquals(2, getJson(assignmentList,excluded).size());

    String archivedTemplate = templatePath + "/" + assignmentTemplateId;
    mvc.perform(delete(archivedTemplate).session(teacher).with(csrf())).andExpect(status().isNoContent());
    mvc.perform(get(templatePath).session(teacher)).andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')]", assignmentTemplateId).isEmpty());
    assertEquals(otherAssignment.path("id"), postJson(otherDeliveryPath, teacher, otherDelivery).path("id"));
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("assignmentTemplateId",assignmentTemplateId,"recipientUserIds",List.of(excludedUserId),"due","2099-12-05","deliveryRequestId",UUID.randomUUID())))).andExpect(status().isNotFound());
    assertTrue(getJson(assignmentList, excluded).toString().contains(supplemental.path("id").asText()));
    mvc.perform(delete("/api/instructor/assignments/" + assignmentId).session(teacher).with(csrf()))
        .andExpect(status().isNoContent());
    assertEquals("matrix-transpose", getJson("/api/learner/assignments/" + assignmentId, selected)
        .path("completedLessonIds").get(0).asText());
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
    postJson("/api/learner/classes/join", student, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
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
    mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", outsider)
        .param("lessonId", "matrix").param("assignmentId", assignmentId)).andExpect(status().isNotFound());

    var validationClass = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Matrix validation", "description", "", "level", "basic"));
    postJson("/api/learner/classes/join", student, Map.of("code", issueJoinCode(mvc, json, teacher, validationClass.path("id").asText())));
    String validationClassId = validationClass.path("id").asText();
    String clockAssignment = matrixValidationAssignment(teacher, validationClassId, "Clock flags");
    fixtures.update("UPDATE algorithms SET config=? WHERE id='matrix'",
        "{\"timeLimit\":300,\"timeLimitsByDifficulty\":{\"medium\":45}}");
    mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", student)
        .param("lessonId", "matrix").param("assignmentId", clockAssignment).param("stageTimers", "true"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(300))
        .andExpect(jsonPath("$.stageTimeLimits").doesNotExist());

    var invalid = issuedMatrix(student, "matrix", matrixValidationAssignment(teacher, validationClassId, "Invalid events"));
    var invalidId = invalid.completion().getClientAttemptId();
    Collections.swap(invalid.events(), 1, 2);
    matrixUpload(student, invalidId, invalid).andExpect(status().isBadRequest());
    Collections.swap(invalid.events(), 1, 2);
    matrixUpload(student, UUID.randomUUID(), invalid).andExpect(status().isBadRequest());
    invalid.events().get(1).put("index", 126);
    uploadMatrix(student, invalid);
    completion(student, invalid.completion()).andExpect(status().isBadRequest());

    var changedBoard = issuedMatrix(student, "matrix", matrixValidationAssignment(teacher, validationClassId, "Wrong board"));
    var changedStage = changedBoard.events().stream().filter(event -> "stage".equals(event.get("kind"))).findFirst().orElseThrow();
    var snapshot = ((JsonNode) changedStage.get("inputSnapshot")).deepCopy();
    ((ArrayNode) snapshot.path("values"))
        .set(0, json.getNodeFactory().numberNode(999));
    changedStage.put("inputSnapshot", snapshot);
    uploadMatrix(student, changedBoard);
    completion(student, changedBoard.completion()).andExpect(status().isBadRequest());

    var skipped = issuedMatrix(student, "matrix", matrixValidationAssignment(teacher, validationClassId, "Missing stage"));
    int stageTwo = 1;
    while (!"stage".equals(skipped.events().get(stageTwo).get("kind"))) stageTwo++;
    skipped.events().subList(1, stageTwo).clear();
    for (int index = 0; index < skipped.events().size(); index++) skipped.events().get(index).put("sequence", index + 1);
    uploadMatrix(student, skipped);
    completion(student, skipped.completion()).andExpect(status().isBadRequest());

    for (int index = 0; index < ids.size(); index++) {
      var issued = issuedMatrix(student, ids.get(index), assignmentId);
      var submission = issued.completion();
      var actions = submission.getActions();
      completion(student, submission).andExpect(status().isBadRequest()); // Full proof without its log.
      uploadMatrix(student, issued);
      var mismatch = new CompleteLessonRequest(submission.getClientAttemptId(), ids.get((index + 1) % ids.size()),
          1, assignmentId, actions);
      completion(student, mismatch).andExpect(status().isBadRequest());
      mismatch = new CompleteLessonRequest(submission.getClientAttemptId(), submission.getLessonId(),
          2, assignmentId, actions);
      completion(student, mismatch).andExpect(status().isBadRequest());
      mismatch = new CompleteLessonRequest(submission.getClientAttemptId(), submission.getLessonId(), 1, null, actions);
      completion(student, mismatch).andExpect(status().isBadRequest());
      completion(outsider, mismatch).andExpect(status().isBadRequest());

      int thirdRound = actions.indexOf(new GameplayActionRequest("round", 2));
      submission.setActions(actions.subList(0, thirdRound));
      completion(student, submission).andExpect(status().isBadRequest()); // Complete log, incomplete proof.
      assertEquals(index, getJson(detailPath, student).path("completedLessonIds").size());
      assertEquals(0, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE client_attempt_id=?",
          Integer.class, submission.getClientAttemptId().toString()));
      issued.events().get(1).put("index", 126);
      matrixUpload(student, submission.getClientAttemptId(), issued).andExpect(status().isConflict());

      submission.setActions(actions);
      postJson(completePath, student, submission);
      postJson(completePath, student, submission);
      assertEquals(index + 1, getJson(detailPath, student).path("completedLessonIds").size());
    }
    assertEquals(5, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE assignment_id=?", Integer.class, assignmentId));

    var completed = getJson(detailPath, student).path("completedLessonIds");
    Set<String> completedIds = new HashSet<>();
    completed.forEach(item -> completedIds.add(item.asText()));
    assertEquals(Set.copyOf(ids), completedIds);
    var instructor = getJson("/api/instructor/state", teacher);
    var row = StreamSupport.stream(instructor.path("students").spliterator(), false)
        .filter(item -> item.path("email").asText().equals(learnerEmail) && item.path("classId").asText().equals(classId))
        .findFirst().orElseThrow();
    assertEquals(5, row.path("completedLessons").asInt());
    assertEquals(5, row.path("assignedLessons").asInt());
    assertEquals(100, row.path("progressPercent").asInt());
  }

  private String matrixValidationAssignment(MockHttpSession teacher, String classId, String title) throws Exception {
    return postJson("/api/instructor/assignments", teacher, Map.of("classId", classId, "title", title,
        "description", "", "status", "Active", "due", "2099-12-01", "lessonIds", List.of("matrix"))).path("id").asText();
  }

  @Test void directAssignmentOnlyRequiresPublicationWhenTheInstructorDeliversIt() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Direct assignment publication", "description", "", "level", "basic"));
    String path = "/api/instructor/assignments";
    var request = new HashMap<String, Object>(Map.of("classId", classroom.path("id").asText(),
        "title", "Draft selection", "description", "", "lessonIds", List.of("selection"), "status", "Draft",
        "due", "2099-12-01"));
    fixtures.update("UPDATE algorithms SET status='Draft' WHERE id='selection'");
    String draft = postJson(path, teacher, request).path("id").asText();
    request.put("status", "Active");
    assertTrue(deliveryFailure(path, teacher, request).contains("selection"));
    mvc.perform(put(path + "/" + draft).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(request))).andExpect(status().isBadRequest());
    assertEquals("Draft", fixtures.scalar("SELECT status FROM assignments WHERE id=?", String.class, draft));
  }

  @Test void publishedLessonsAreRecheckedWhenDeliveringAnExistingTemplate() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Publication check", "description", "", "level", "basic"));
    String email = "publication-check@example.test";
    postJson("/api/learner/classes/join", learner(email), Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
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
    postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    var config = Map.of("input", List.of(2, 1), "timeLimitSeconds", 30, "difficulty", "easy");
    var sortConfig = Map.of("input", List.of(2, 1), "timeLimitSeconds", 30, "difficulty", "easy", "sortOrder", "ascending");
    String assignment = postJson("/api/instructor/assignments", teacher,
        Map.of("classId", classroom.path("id").asText(), "title", "Two timed lessons", "description", "",
            "status", "Active", "due", "2099-12-01", "lessonIds", List.of("selection", "stack-push"),
            "lessonConfigs", Map.of("selection", sortConfig, "stack-push", config))).path("id").asText();
    String expiredAssignment = postJson("/api/instructor/assignments", teacher,
        Map.of("classId", classroom.path("id").asText(), "title", "Timed out lessons", "description", "",
            "status", "Active", "due", "2099-12-01", "lessonIds", List.of("selection", "stack-push"),
            "lessonConfigs", Map.of("selection", sortConfig, "stack-push", config))).path("id").asText();
    for (String lesson : List.of("selection", "stack-push")) {
      boolean sort = "selection".equals(lesson);
      String issuePath = "/api/game/me/" + (sort ? "sort" : "collection") + "-challenges";
      String old = issueTimed(token, issuePath, expiredAssignment, lesson);
      var row = challenges.findById(old).orElseThrow();
      Instant limit = row.getIssuedAt().plusSeconds(30);
      assertTrue(row.acceptsSubmissionAt(limit.minusNanos(1)));
      assertFalse(row.acceptsSubmissionAt(limit));
      assertFalse(row.acceptsSubmissionAt(limit.plusNanos(1)));
      var actions = sort ? List.of(Map.of("action", "select", "index", 1)) :
          List.of(Map.of("action", "push", "index", 0), Map.of("action", "push", "index", 1));
      var body = new HashMap<String, Object>(Map.of("clientAttemptId", old, "lessonId", lesson,
          "stage", 1, "assignmentId", expiredAssignment, "actions", actions));
      fixtures.update("UPDATE game_challenges SET issued_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE id=?", old);
      var late = completion(token, body).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
      assertTrue(late.contains("hết hạn"));
      body.put("issuedAt", Instant.now());
      body.put("timeLimitSeconds", 3600);
      completion(token, body).andExpect(status().isBadRequest());
      body.remove("issuedAt");
      body.remove("timeLimitSeconds");
      mvc.perform(post(issuePath).header("Authorization", token).param("lessonId", lesson)
          .param("assignmentId", expiredAssignment)).andExpect(status().isCreated());
      String fresh = issueTimed(token, issuePath, assignment, lesson);
      assertNotEquals(old, fresh);
      completion(token, body).andExpect(status().isBadRequest());
      fixtures.update("UPDATE algorithms SET config = '{\"timeLimit\":3600}' WHERE id=?", lesson);
      assertEquals(30, challenges.findById(fresh).orElseThrow().getTimeLimitSeconds());
      body.put("clientAttemptId", fresh);
      body.put("assignmentId", assignment);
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

  private record MatrixRun(CompleteLessonRequest completion, List<Map<String, Object>> events) {}

  private void uploadMatrix(String token, MatrixRun run) throws Exception {
    matrixUpload(token, run.completion().getClientAttemptId(), run).andExpect(status().isOk());
  }

  private ResultActions matrixUpload(String token, UUID logId, MatrixRun run) throws Exception {
    var submission = run.completion();
    var events = run.events();
    var payload = Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "gameplay-v1"),
        Map.entry("lessonId", submission.getLessonId()), Map.entry("mode", "play"), Map.entry("source", "classroom"),
        Map.entry("assignmentId", submission.getAssignmentId()), Map.entry("difficulty", "easy"), Map.entry("stage", 1),
        Map.entry("serverChallengeId", submission.getClientAttemptId()),
        Map.entry("startedAt", events.getFirst().get("occurredAt")), Map.entry("inputSnapshot", events.getFirst().get("inputSnapshot")),
        Map.entry("events", events));
    return mvc.perform(put("/api/game/me/learning-attempts/" + logId).header("Authorization", token)
        .param("format", "gameplay-v1").contentType("application/json").content(json.writeValueAsString(payload)));
  }

  private MatrixRun issuedMatrix(String token, String lesson, String assignment) throws Exception {
    var response = mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("assignmentId", assignment))
        .andExpect(status().isCreated()).andReturn().getResponse();
    var challenge = json.readTree(response.getContentAsString());
    var boards = challenge.path("boards");
    assertEquals(3, boards.size());
    var actions = new ArrayList<GameplayActionRequest>();
    var events = new ArrayList<Map<String, Object>>();
    for (int round = 0; round < boards.size(); round++) {
      actions.add(new GameplayActionRequest("round", round));
      var board = boards.get(round);
      assertEquals(round + 1, board.path("stage").asInt());
      events.add(matrixEvent(events.size() + 1, round == 0 ? "started" : "stage", Map.of("inputSnapshot", board)));
      int first = actions.size();
      int rows = board.path("rows").asInt(), columns = board.path("columns").asInt();
      switch (board.path("phase").asText()) {
        case "locate" -> board.path("targets").forEach(cell ->
            actions.add(new GameplayActionRequest("select", cell.asInt())));
        case "place" -> {
          var holes = board.path("holes");
          for (int card = 0; card < holes.size(); card++)
            actions.add(new GameplayActionRequest("place", card, holes.get(card).asInt()));
        }
        case "traverse" -> {
          if (board.hasNonNull("graph")) actions.addAll(traverseMatrixGraph(lesson, board, rows * columns, columns));
          else traverseMatrix(lesson, rows, columns).forEach(cell ->
              actions.add(new GameplayActionRequest("select", cell)));
        }
        default -> fail("Unexpected Matrix phase");
      }
      for (var action : actions.subList(first, actions.size())) {
        var fields = new HashMap<String, Object>(Map.of("action", action.action(), "index", action.index(),
            "clientOutcome", "accepted"));
        if (action.target() != null) fields.put("target", action.target());
        events.add(matrixEvent(events.size() + 1, "action", fields));
      }
    }
    events.add(matrixEvent(events.size() + 1, "completed", Map.of()));
    var completion = new CompleteLessonRequest(UUID.fromString(challenge.path("clientAttemptId").asText()), lesson, 1, assignment, actions);
    return new MatrixRun(completion, events);
  }

  static List<GameplayActionRequest> traverseMatrixGraph(String lesson, JsonNode board, int count, int columns) {
    var neighbors = new ArrayList<List<Integer>>();
    for (int i = 0; i < count; i++) neighbors.add(new ArrayList<>());
    for (var edge : board.path("graph").path("links")) {
      int a = edge.get(0).asInt(), b = edge.get(1).asInt();
      neighbors.get(a).add(b);
      neighbors.get(b).add(a);
    }
    var slots = board.path("graph").path("slots");
    var offsets = List.of(-columns, 1, columns, -1);
    for (int cell = 0; cell < count; cell++) {
      int from = slots.get(cell).asInt();
      neighbors.get(cell).sort(Comparator.comparingInt(next -> offsets.indexOf(slots.get(next).asInt() - from)));
    }
    var actions = new ArrayList<GameplayActionRequest>();
    var visited = new HashSet<Integer>();
    if ("matrix-dfs".equals(lesson)) {
      assertTrue(solveMatrixBranch(0, count - 1, neighbors, visited, actions));
    } else {
      var queue = new ArrayDeque<Integer>();
      queue.add(0);
      visited.add(0);
      while (!queue.isEmpty()) {
        int cell = queue.removeFirst();
        actions.add(new GameplayActionRequest("select", cell));
        if (cell == count - 1) break;
        for (int next : neighbors.get(cell)) if (visited.add(next)) queue.addLast(next);
      }
    }
    return actions;
  }

  private static boolean solveMatrixBranch(int cell, int goal, List<List<Integer>> neighbors, Set<Integer> visited,
      List<GameplayActionRequest> actions) {
    visited.add(cell);
    actions.add(new GameplayActionRequest("select", cell));
    if (cell == goal) return true;
    for (int next : neighbors.get(cell))
      if (!visited.contains(next) && solveMatrixBranch(next, goal, neighbors, visited, actions)) return true;
    actions.add(new GameplayActionRequest("backtrack", cell));
    return false;
  }

  static List<Integer> traverseMatrix(String lesson, int rows, int columns) {
    var order = new ArrayList<Integer>();
    if ("matrix-spiral".equals(lesson)) {
      int[] dr = {0, 1, 0, -1}, dc = {1, 0, -1, 0};
      int r = 0, c = 0, direction = 0;
      for (int step = 0; step < rows * columns; step++) {
        order.add(r * columns + c);
        int nr = r + dr[direction], nc = c + dc[direction];
        if (nr < 0 || nr >= rows || nc < 0 || nc >= columns || order.contains(nr * columns + nc))
          direction = (direction + 1) % 4;
        r += dr[direction];
        c += dc[direction];
      }
    } else for (int cell = 0; cell < rows * columns; cell++) order.add(cell);
    return order;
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
      postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
      // Preserve old memberships to cover imported data and historical role changes.
      fixtures.update("UPDATE app_users SET role=? WHERE email=?", role.code(), email);
    }
    var students = getJson("/api/instructor/state", teacher).path("students");
    assertEquals(1, students.size());
    assertEquals("reports-learner@example.test", students.get(0).path("email").asText());
    var practice = getJson("/api/instructor/classes/" + classId + "/practice", teacher).path("students");
    assertEquals(1, practice.size());
    for (String page : List.of("gradebook", "roster")) {
      var visible = getJson("/api/instructor/classes/" + classId + "/" + page, teacher).path("students");
      assertEquals(1, visible.size());
      assertEquals(students.path(0).path("userId"), visible.path(0).path("userId"));
    }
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
    assertEquals(8,issueJoinCode(mvc, json, teacher, classroom.path("id").asText()).length());
    String studentEmail = "classroom-student@example.test";
    String outsiderEmail = "classroom-outsider@example.test";
    var student=learner(studentEmail);
    var outsider=learner(outsiderEmail);
    mvc.perform(get("/api/learner/classes")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes").session(teacher)).andExpect(status().isUnauthorized());
    postJson("/api/learner/classes/join",student,Map.of("code",issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    assertEquals(cid,getJson("/api/learner/classes",student).get(0).path("id").asText());
    assertTrue(getJson("/api/learner/classes",outsider).isEmpty());
    // Game profile fields are initialized lazily on first game API access (not at login).
    assertNoGameProfiles(studentEmail, outsiderEmail);
    mvc.perform(get("/api/learner/classes").header("Authorization","Bearer expired")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes/"+cid+"/assignments").header("Authorization",outsider)).andExpect(status().isNotFound());
    var q=Map.of("id","q1","prompt","Pick A","options",List.of(Map.of("id","a","text","A"),Map.of("id","b","text","B")),"correctOptionId","a","explanation","A is correct","points",3);
    var quiz=postJson("/api/instructor/quizzes",teacher,Map.of("classId",cid,"title","Classroom Quiz","description","","status","Published", "due","2099-12-01","questions",List.of(q),"materialIds",List.of(),
        "recipientUserIds",List.of(fixtures.scalar("SELECT id FROM app_users WHERE email = ?", String.class, studentEmail))));
    String qid=quiz.path("id").asText();
    mvc.perform(get("/api/learner/classes/"+cid+"/assignments").header("Authorization",student))
        .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(qid));
    mvc.perform(get("/api/learner/assignments/"+qid).header("Authorization",student)).andExpect(jsonPath("$.questions[0].correctIndex").doesNotExist());
    var submission=quizAnswer("/api/learner/assignments/"+qid+"/attempts",student,"q1","a");
    var result=postJson("/api/learner/assignments/"+qid+"/attempts",student,submission);
    assertEquals(100,result.path("scorePercent").asInt());
    assertEquals(result,postJson("/api/learner/assignments/"+qid+"/attempts",student,submission));
    assertEquals(1,getJson("/api/learner/assignments/"+qid+"/attempts",student).size());
    mvc.perform(delete("/api/learner/classes/"+cid).header("Authorization",student).with(csrf())).andExpect(status().isNoContent());
    assertTrue(getJson("/api/learner/classes",student).isEmpty());
    mvc.perform(get("/api/learner/assignments/"+qid).header("Authorization",student)).andExpect(status().isNotFound());
    allowReturn(teacher, cid, fixtures.scalar("SELECT id FROM app_users WHERE email = ?", String.class, studentEmail));
    postJson("/api/learner/classes/join",student,Map.of("code",issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    assertEquals(1,getJson("/api/learner/assignments/"+qid+"/attempts",student).size());
    assertNoGameProfiles(studentEmail, outsiderEmail);
    assertEquals(3, fixtures.scalar("""
        select count(*) from player_achievements achievement
        join app_users account on account.id = achievement.user_id
        where account.email = ? and achievement.achievement_id in ('class-join', 'quiz-first', 'quiz-perfect')
        """, Integer.class, studentEmail));
    assertEquals(0, fixtures.scalar("""
        select count(*) from player_achievements achievement
        join app_users account on account.id = achievement.user_id
        where account.email = ?
        """, Integer.class, outsiderEmail));
    assertEquals(0, fixtures.scalar("""
        SELECT COUNT(*) FROM completion_records completion
        JOIN app_users account ON account.id = completion.user_id
        WHERE account.email IN (?, ?) AND completion.award_recorded
        """, Integer.class, studentEmail, outsiderEmail));
  }

  @Test void timedQuizLimitsNewSubmissionsAndKeepsIdempotentRetries() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Timed quiz", "description", "", "level", "basic"));
    String classId = classroom.path("id").asText();
    String student = learner("timed-quiz@example.test");
    postJson("/api/learner/classes/join", student, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    var question = Map.of("id", "q1", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "A is correct", "points", 1);
    String studentId = fixtures.scalar("SELECT id FROM app_users WHERE email = 'timed-quiz@example.test'", String.class);
    for (boolean allowRetake : List.of(false, true)) {
      var quiz = postJson("/api/instructor/quizzes", teacher, Map.of(
          "classId", classId, "title", "Timed quiz " + allowRetake, "description", "", "status", "Published",
          "due", "2099-12-01", "dueTime", "18:30", "maxAttempts", 2, "allowRetake", allowRetake,
          "questions", List.of(question), "recipientUserIds", List.of(studentId)));
      assertEquals(LocalTime.of(18, 30), LocalTime.parse(quiz.path("dueTime").asText()));
      assertEquals("18:30:00", fixtures.scalar("SELECT due_time::text FROM quizzes WHERE id = ?",
          String.class, quiz.path("id").asText()));
      String path = "/api/learner/assignments/" + quiz.path("id").asText();
      mvc.perform(get(path).header("Authorization", student)).andExpect(status().isOk())
          .andExpect(jsonPath("$.dueAt").value("2099-12-01T11:30:00Z"))
          .andExpect(jsonPath("$.preciseDeadline").value(true))
          .andExpect(jsonPath("$.maxAttempts").value(1))
          .andExpect(jsonPath("$.allowRetake").value(false))
          .andExpect(jsonPath("$.questions[0].correctIndex").doesNotExist());
      mvc.perform(get(path).header("Authorization", student)).andExpect(status().isOk());
      mvc.perform(post(path + "/attempts").header("Authorization", student).contentType("application/json")
          .content(json.writeValueAsString(Map.of("clientAttemptId", UUID.randomUUID(), "answers",
              List.of(Map.of("questionId", "unknown", "selectedIndex", 0)))))).andExpect(status().isBadRequest());
      var first = quizAnswer(path + "/attempts", student, "q1", "a");
      var result = postJson(path + "/attempts", student, first);
      assertEquals(result, postJson(path + "/attempts", student, first));
      mvc.perform(get(path).header("Authorization", student)).andExpect(status().isOk())
          .andExpect(jsonPath("$.questions").isEmpty()).andExpect(jsonPath("$.canPlay").value(false));
      mvc.perform(post(path + "/start").header("Authorization", student).contentType("application/json")
          .content(json.writeValueAsString(Map.of("deviceId","test-device"))))
          .andExpect(status().isConflict());
      assertEquals(1, getJson(path + "/attempts", student).size());
      fixtures.update("UPDATE quizzes SET due = DATE '2000-01-01', due_time = TIME '00:00' WHERE id = ?",
          quiz.path("id").asText());
      assertEquals(result, postJson(path + "/attempts", student, first));
      mvc.perform(post(path + "/start").header("Authorization", student).contentType("application/json")
          .content(json.writeValueAsString(Map.of("deviceId","test-device")))).andExpect(status().isConflict());
    }
  }

  @Test void directDeliveryRejectsPastDatesWithoutATimeButAllowsDraftsAndToday() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var room = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Deadline class", "description", "", "level", "basic"));
    var today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    var payload = new HashMap<String, Object>(Map.of("classId", room.path("id").asText(),
        "title", "Deadline", "description", "", "lessonIds", List.of("linear"),
        "status", "Active", "due", today.minusDays(1)));
    var endpoint = "/api/instructor/assignments";
    mvc.perform(post(endpoint).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.due").isString());
    payload.put("status", "Draft");
    var draft = postJson(endpoint, teacher, payload);
    payload.put("status", "Active");
    String update = endpoint + "/" + draft.path("id").asText();
    mvc.perform(put(update).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.due").isString());
    payload.put("due", today);
    mvc.perform(put(update).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("Active"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"linear", "binary"})
  void replayRestoresAnInProgressSearchWithinItsOriginalDeadline(String lesson) throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Search retry", "description", "", "level", "basic"));
    String cid = classroom.path("id").asText();
    String token = learner("retry-" + lesson + "@example.test");
    postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, cid)));
    String aid = postJson("/api/instructor/assignments", teacher, Map.of("classId", cid, "title", "Search",
        "description", "", "status", "Active", "due", "2099-12-01", "lessonIds", List.of("linear", "binary"))).path("id").asText();
    String path = "/api/game/me/search-challenges", key = UUID.randomUUID().toString();
    var request = post(path).header("Authorization", token).param("lessonId", lesson)
        .param("assignmentId", aid).param("clientRequestId", key);
    var original = json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    String id = original.path("clientAttemptId").asText();
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '5 seconds' WHERE id=?", id);
    var replay = json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    for (String field : List.of("clientAttemptId", "input", "target", "difficulty", "timeLimitSeconds"))
      assertEquals(original.get(field), replay.get(field), field);
    assertTrue(replay.path("elapsedSinceIssueMs").asLong() >= 4900);
    mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson)
        .param("clientRequestId", key)).andExpect(status().isBadRequest());
    mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson)
        .param("assignmentId", aid).param("clientRequestId", UUID.randomUUID().toString())).andExpect(status().isCreated());
    mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson.equals("linear") ? "binary" : "linear")
        .param("assignmentId", aid).param("clientRequestId", key)).andExpect(status().isConflict());
    assertEquals(2, fixtures.scalar("SELECT count(*) FROM game_challenges WHERE assignment_id=?", Integer.class, aid));
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '2 days' WHERE id=?", id);
    mvc.perform(request).andExpect(status().isConflict());
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '5 seconds' WHERE id=?", id);
    boolean separateLog = lesson.equals("linear");
    fixtures.update("""
        INSERT INTO learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, status)
        SELECT user_id, ?, lesson_id, ?, issued_at, 'in_progress' FROM game_challenges WHERE id=?
        """, separateLog ? UUID.randomUUID().toString() : id,
        separateLog ? json.writeValueAsString(Map.of("serverChallengeId", id)) : "{}", id);
    mvc.perform(request).andExpect(status().isCreated());
  }

  @Test void incompatibleClientsCannotConsumeAnAssignedSearchOrGraphAttempt() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    String cid = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Client compatibility", "description", "", "level", "basic")).path("id").asText();
    String token = learner("assigned-compatibility@example.test");
    postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, cid)));
    var levels = Map.of("linear", "easy", "binary", "medium", "graph-basics", "hard");
    var configs = new HashMap<String, Object>();
    levels.forEach((id, difficulty) -> configs.put(id, Map.of("difficulty", difficulty)));
    String aid = postJson("/api/instructor/assignments", teacher, Map.of(
        "classId", cid, "title", "Assigned levels", "description", "", "status", "Active",
        "due", "2099-12-01", "lessonIds", levels.keySet(), "lessonConfigs", configs)).path("id").asText();
    for (String lesson : levels.keySet()) {
      boolean graph = lesson.equals("graph-basics");
      var request = post("/api/game/me/" + (graph ? "graph" : "search") + "-challenges")
          .header("Authorization", token).param("assignmentId", aid).param("lessonId", lesson);
      if (graph) request.param("client", "unity").param("randomInput", "true").param("level", "0");
      else request.param("difficulty", "hard");
      mvc.perform(request).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("Hãy cập nhật ứng dụng để nhận đúng độ khó của bài giao."));
      request.param("clientRequestId", UUID.randomUUID().toString());
      mvc.perform(request).andExpect(status().isBadRequest());
      mvc.perform(get("/api/game/me/assignment-lesson-access").header("Authorization", token)
          .param("assignmentId", aid).param("lessonId", lesson).param("starting", "true"))
          .andExpect(status().isNoContent());
      request.param("acceptAssignedDifficulty", "true");
      var issued = json.readTree(mvc.perform(request).andExpect(status().isCreated())
          .andExpect(jsonPath("$.difficulty").value(levels.get(lesson))).andReturn().getResponse().getContentAsString());
      assertEquals(levels.get(lesson), challenges.findById(issued.path("clientAttemptId").asText()).orElseThrow().getDifficulty());
    }
    assertEquals(3, fixtures.scalar("SELECT count(*) FROM game_challenges WHERE assignment_id=?", Integer.class, aid));
  }

  @Test void unconfiguredSearchAndGraphUseTheSameClassroomLevelAndClockInPreviewAndPlay() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    String cid = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Classroom defaults", "description", "", "level", "basic")).path("id").asText();
    String token = learner("classroom-defaults@example.test");
    postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, cid)));
    var lessons = List.of("graph-basics", "bfs", "dfs", "dijkstra", "linear", "binary");
    for (String id : lessons)
      fixtures.update("UPDATE algorithms SET config=? WHERE id=?",
          "{\"timeLimit\":240,\"timeLimitsByDifficulty\":{\"easy\":300,\"hard\":90}}", id);
    String aid = postJson("/api/instructor/assignments", teacher, Map.of("classId", cid, "title", "Defaults",
        "description", "", "status", "Active", "due", "2099-12-01", "lessonIds", lessons)).path("id").asText();
    var preview = getJson("/api/game/instructor-preview/assignments/" + aid,
        gameToken("instructor@algoventure.edu", "Instructor@Test123")).at("/assignment/lessonConfigs");
    var learner = getJson("/api/learner/assignments/" + aid, token).path("lessonConfigs");
    assertEquals(0, fixtures.scalar("SELECT count(*) FROM game_challenges WHERE assignment_id=?", Integer.class, aid));
    for (String lesson : lessons) {
      boolean basics = lesson.equals("graph-basics");
      String expected = basics ? "easy" : "hard";
      int seconds = 300;
      assertEquals(expected, preview.path(lesson).path("difficulty").asText(), lesson);
      assertEquals(seconds, preview.path(lesson).path("timeLimitSeconds").asInt(), lesson);
      assertEquals(expected, learner.path(lesson).path("difficulty").asText(), lesson);
      boolean search = lesson.equals("linear") || lesson.equals("binary");
      var request = post("/api/game/me/" + (search ? "search" : "graph") + "-challenges")
          .header("Authorization", token).param("assignmentId", aid).param("lessonId", lesson)
          .param("clientRequestId", UUID.randomUUID().toString()).param("acceptAssignedDifficulty", "true");
      if (search) request.param("difficulty", "easy");
      else request.param("client", "unity").param("randomInput", "true").param("level", basics ? "2" : "0");
      mvc.perform(request).andExpect(status().isCreated())
          .andExpect(jsonPath("$.difficulty").value(expected)).andExpect(jsonPath("$.timeLimitSeconds").value(seconds));
    }
  }

  @Test void assignedBoardsRecoverOriginalInputDifficultyAndTimerAcrossAllChallengeFamilies() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Board recovery", "description", "", "level", "basic"));
    String cid = classroom.path("id").asText();
    String token = learner("board-recovery@example.test");
    postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, cid)));
    var families = Map.ofEntries(Map.entry("selection", "sort"), Map.entry("insertion", "sort"),
        Map.entry("stack-peek", "collection"), Map.entry("queue-mixed", "collection"), Map.entry("dfs", "graph"),
        Map.entry("tree-bfs", "tree-traversal"), Map.entry("bst-insert", "tree-work"), Map.entry("matrix", "matrix"),
        Map.entry("linked-search", "linked-route"), Map.entry("linked-insertion", "linked-route"),
        Map.entry("linear", "search"), Map.entry("binary", "search"));
    fixtures.update("UPDATE algorithms SET config=? WHERE id='selection'",
        "{\"timeLimit\":300,\"timeLimitsByDifficulty\":{\"hard\":90}}");
    String aid = postJson("/api/instructor/assignments", teacher, Map.of("classId", cid, "title", "Recover",
        "description", "", "status", "Active", "due", "2099-12-01", "lessonIds", families.keySet(),
        "lessonConfigs", Map.of("dfs", Map.of("difficulty", "medium", "timeLimitSeconds", 75),
            "linear", Map.of("difficulty", "easy", "timeLimitSeconds", 60),
            "binary", Map.of("difficulty", "medium", "timeLimitSeconds", 120)))).path("id").asText();
    var preview = getJson("/api/game/instructor-preview/assignments/" + aid,
        gameToken("instructor@algoventure.edu", "Instructor@Test123"));
    assertEquals(300, preview.at("/assignment/lessonConfigs/selection/timeLimitSeconds").asInt());
    for (var entry : families.entrySet()) {
      String lesson = entry.getKey(), key = UUID.randomUUID().toString();
      String path = "/api/game/me/" + entry.getValue() + "-challenges";
      var request = post(path).header("Authorization", token).param("lessonId", lesson)
          .param("client", "unity").param("level", "2").param("stage", "1").param("randomInput", "true")
          .param("acceptAssignedDifficulty", "true")
          .param("includeNodes", "true").param("randomRules", "true").param("treeActionVersion", "1")
          .param("ordering", "true").param("collectionRulesVersion", "2").param("clientRequestId", key);
      mvc.perform(request).andExpect(status().isBadRequest());
      request.param("assignmentId", aid);
      var original = json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
      String id = original.path("clientAttemptId").asText();
      assertFalse(original.has("elapsedSinceIssueMs"), lesson);
      if (lesson.equals("selection")) assertEquals(300, original.path("timeLimitSeconds").asInt());
      if (Set.of("dfs", "linear", "binary").contains(lesson)) {
        var config = preview.at("/assignment/lessonConfigs/" + lesson);
        assertEquals(config.get("difficulty"), original.get("difficulty"), lesson);
        assertEquals(config.get("timeLimitSeconds"), original.get("timeLimitSeconds"), lesson);
        assertEquals(config.path("difficulty").asText(), challenges.findById(id).orElseThrow().getDifficulty());
        if (lesson.equals("linear")) assertEquals(5, original.path("input").size());
        if (lesson.equals("binary")) assertEquals(9, original.path("input").size());
      }
      fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '5 seconds' WHERE id=?", id);
      var replay = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(
          mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
      assertTrue(replay.remove("elapsedSinceIssueMs").asLong() >= 4900, lesson);
      assertEquals(original, replay, lesson);
      if (lesson.startsWith("linked-"))
        mvc.perform(post(path).header("Authorization", token).param("lessonId", lesson).param("stage", "2")
            .param("assignmentId", aid).param("clientRequestId", key)).andExpect(status().isConflict());
      fixtures.update("""
          INSERT INTO learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, status)
          SELECT user_id, id, lesson_id, '{}', issued_at, 'in_progress' FROM game_challenges WHERE id=?
          """, id);
      mvc.perform(request).andExpect(status().isCreated());
    }
    assertEquals(families.size(), fixtures.scalar("SELECT count(*) FROM game_challenges WHERE assignment_id=?", Integer.class, aid));
  }

  @Test void assignmentDeliveryAllowsRetriesInStageOrderUntilDeadline() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Timed challenge", "description", "", "level", "basic"));
    String classId = classroom.path("id").asText();
    String student = learner("timed-challenge@example.test");
    postJson("/api/learner/classes/join", student, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    String userId = fixtures.scalar("SELECT id FROM app_users WHERE email = 'timed-challenge@example.test'", String.class);
    var template = postJson("/api/instructor/assignment-templates", teacher, Map.of(
        "title", "Practice with one start", "description", "", "algorithmIds", List.of("linear", "binary", "linked-traversal")));
    String deliveryPath = "/api/instructor/classes/" + classId + "/assignment-deliveries";
    var payload = new HashMap<String, Object>(Map.of(
        "assignmentTemplateId", template.path("id").asText(), "recipientUserIds", List.of(userId),
        "deliveryRequestId", UUID.randomUUID(),
        "maxAttempts", 9, "allowRetake", true));
    var today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    payload.put("due", today.minusDays(1));
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.due").isString());
    payload.put("due", today);
    payload.put("dueTime", "00:00");
    mvc.perform(post(deliveryPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.dueTime").isString());
    assertEquals(0L, fixtures.scalar("SELECT COUNT(*) FROM assignments WHERE class_id = ?", Long.class, classId));

    payload.put("due", "2099-12-01");
    var delivery = postJson(deliveryPath, teacher, payload);
    assertTrue(delivery.path("maxAttempts").isNull());
    assertTrue(delivery.path("allowRetake").asBoolean());
    assertEquals(LocalTime.MIDNIGHT, LocalTime.parse(delivery.path("dueTime").asText()));
    String assignmentId = delivery.path("id").asText();
    assertEquals("2099-11-30T17:00:00Z",
        getJson("/api/learner/assignments/" + assignmentId, student).path("dueAt").asText());
    for (String lesson : List.of("linear", "binary")) {
      var preflight = "/api/game/me/assignment-lesson-access";
      mvc.perform(get(preflight).header("Authorization", student).param("assignmentId", assignmentId)
          .param("lessonId", lesson)).andExpect(status().isNoContent());
      mvc.perform(post("/api/game/me/search-challenges").header("Authorization", student)
          .param("lessonId", lesson).param("difficulty", "hard").param("assignmentId", assignmentId))
          .andExpect(status().isCreated());
      mvc.perform(get(preflight).header("Authorization", student).param("assignmentId", assignmentId)
          .param("lessonId", lesson).param("starting", "true")).andExpect(status().isNoContent());
      mvc.perform(get(preflight).header("Authorization", student).param("assignmentId", assignmentId)
          .param("lessonId", lesson)).andExpect(status().isNoContent());
      assertEquals(1, getJson("/api/learner/assignments/" + assignmentId, student)
          .path("startedLessonStages").path(lesson).get(0).asInt());
      mvc.perform(post("/api/game/me/search-challenges").header("Authorization", student)
          .param("lessonId", lesson).param("difficulty", "hard").param("assignmentId", assignmentId))
          .andExpect(status().isCreated());
    }
    for (int retry=0; retry<2; retry++) {
      var route = "/api/game/me/linked-route-challenges";
      mvc.perform(post(route).header("Authorization", student).param("lessonId", "linked-traversal")
          .param("stage", "1").param("assignmentId", assignmentId)).andExpect(status().isCreated());
      mvc.perform(post(route).header("Authorization", student).param("lessonId", "linked-traversal")
          .param("stage", "2").param("assignmentId", assignmentId)).andExpect(status().isConflict());
    }
    var startedStages = getJson("/api/learner/assignments/" + assignmentId, student)
        .path("startedLessonStages").path("linked-traversal");
    assertEquals(1, startedStages.size());
    assertEquals(1,startedStages.get(0).asInt());
    fixtures.update("UPDATE assignments SET due = (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date WHERE id = ?", assignmentId);
    mvc.perform(get("/api/game/me/assignment-lesson-access").header("Authorization", student)
        .param("assignmentId", assignmentId).param("lessonId", "linear")).andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void quizPublicationScopesAccessReportsAndRetries(boolean useDraft) throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var room = postJson("/api/instructor/classes", teacher, Map.of(
        "name", "Selected quiz " + useDraft, "description", "", "level", "basic"));
    String classId = room.path("id").asText();
    String code = issueJoinCode(mvc, json, teacher, room.path("id").asText());
    String selected = learner("quiz-selected@example.test");
    String excluded = learner("quiz-excluded@example.test");
    String stale = learner("quiz-stale@example.test");
    for (String token : List.of(selected, excluded, stale))
      postJson("/api/learner/classes/join", token, Map.of("code", code));
    String selectedId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-selected@example.test'", String.class);
    String excludedId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-excluded@example.test'", String.class);
    String staleId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-stale@example.test'", String.class);
    String excludedEnrollment = fixtures.scalar("SELECT id FROM enrollments WHERE class_id=? AND user_id=?",
        String.class, classId, excludedId);
    mvc.perform(delete("/api/learner/classes/" + classId).header("Authorization", stale).with(csrf()))
        .andExpect(status().isNoContent());

    String quizApi = "/api/instructor/quizzes";
    String list = "/api/learner/classes/" + classId + "/assignments";
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "", "points", 1);
    var payload = new LinkedHashMap<String, Object>(Map.of("classId", classId, "title", "Array Quiz",
        "description", "", "status", "Draft", "questions", List.of(question), "due", "2099-12-01", "dueTime", "21:30"));
    String draftId = null;
    if (useDraft) {
      var draft = postJson(quizApi, teacher, payload);
      draftId = draft.path("id").asText();
      assertTrue(getJson(list, selected).isEmpty());
      assertEquals(0, fixtures.scalar("SELECT count(*) FROM quiz_recipients WHERE quiz_id=?", Integer.class, draftId));
    }
    String publishPath = draftId == null ? quizApi : quizApi + "/" + draftId;
    var method = draftId == null ? org.springframework.http.HttpMethod.POST : org.springframework.http.HttpMethod.PUT;
    payload.put("status", "Published");
    mvc.perform(request(method, publishPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
    payload.put("recipientUserIds", List.of(selectedId, selectedId));
    mvc.perform(request(method, publishPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
    payload.put("recipientUserIds", List.of(selectedId, staleId));
    mvc.perform(request(method, publishPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isConflict());
    assertTrue(getJson(list, selected).isEmpty());

    payload.put("recipientUserIds", List.of(selectedId));
    payload.put("publishRequestId", UUID.randomUUID());
    int publicationStatus = draftId == null ? 201 : 200;
    var publication = request(method, publishPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload));
    var saved = json.readTree(mvc.perform(publication).andExpect(status().is(publicationStatus))
        .andReturn().getResponse().getContentAsString());
    assertEquals(1, saved.path("recipientCount").asInt());
    String quizId = saved.path("id").asText();
    if (draftId != null) assertEquals(draftId, quizId);
    mvc.perform(publication).andExpect(status().is(publicationStatus)).andExpect(jsonPath("$.id").value(quizId));
    payload.put("recipientUserIds", List.of(excludedId));
    mvc.perform(request(method, publishPath).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isConflict());
    assertEquals(quizId, getJson(list, selected).get(0).path("id").asText());
    assertTrue(getJson(list, excluded).isEmpty());

    String learnerPath = "/api/learner/assignments/" + quizId;
    for (String path : List.of(learnerPath, learnerPath + "/attempts"))
      mvc.perform(get(path).header("Authorization", excluded)).andExpect(status().isNotFound());
    var submission = quizAnswer(learnerPath + "/attempts", selected, "q", "a");
    mvc.perform(post(learnerPath + "/attempts").header("Authorization", excluded).contentType("application/json")
        .content(json.writeValueAsString(submission))).andExpect(status().isNotFound());

    var summary = getJson("/api/instructor/state", teacher).path("students");
    for (var student : summary) {
      if (!classId.equals(student.path("classId").asText())) continue;
      assertEquals(selectedId.equals(student.path("userId").asText()) ? "2099-12-01" : "",
          student.path("nextDue").asText(""));
    }
    assertEquals(100, postJson(learnerPath + "/attempts", selected, submission).path("scorePercent").asInt());
    String classPath = "/api/instructor/classes/" + classId;
    String reports = classPath + "/quizzes/" + quizId + "/results";
    assertEquals(1, getJson(reports, teacher).path("total").asInt());
    assertEquals(0, getJson(reports + "?q=quiz-excluded", teacher).path("total").asInt());
    assertEquals(1, getJson(reports + "/questions", teacher).path("latestSubmissions").asInt());
    String excludedPath = classPath + "/students/" + excludedEnrollment;
    assertTrue(getJson(excludedPath + "/progress", teacher).path("quizzes").isEmpty());
    mvc.perform(get(excludedPath + "/quizzes/" + quizId).session(teacher)).andExpect(status().isNotFound());

    // A quiz without proof of delivery must not follow the live roster.
    String legacyId = store.id();
    fixtures.update("INSERT INTO quizzes(id,class_id,title,description,status,questions) VALUES (?,?,?,?,?,?)",
        legacyId, classId, "Legacy quiz", "", "Published", saved.path("questions").toString());
    allowReturn(teacher, classId, staleId);
    postJson("/api/learner/classes/join", stale, Map.of("code", code));
    var rejoined = getJson(list, stale);
    assertTrue(rejoined.isEmpty());
    mvc.perform(get("/api/learner/assignments/" + legacyId).header("Authorization", stale))
        .andExpect(status().isNotFound());
  }

  @Test
  void quizDraftWritesAcceptIncompleteContentAndValidateBeforeDelivery() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    String library = "/api/instructor/quiz-templates";
    var question = new LinkedHashMap<String, Object>(Map.of("id", "q", "prompt", "Chọn đáp án",
        "options", List.of(Map.of("id", "a", "text", "ĐÚNG"), Map.of("id", "b", "text", "Sai")),
        "correctOptionId", "a", "explanation", "", "points", 4));
    var content = new LinkedHashMap<String, Object>(Map.of(
        "title", "Kiểm tra lưu quiz", "description", "", "questions", List.of()));
    var saved = postJson(library, teacher, content);
    assertTrue(saved.path("questions").isEmpty());
    String path = library + "/" + saved.path("id").asText();
    var invalid = new LinkedHashMap<>(question);
    invalid.put("options", List.of(Map.of("id", "a", "text", "ĐÚNG"), Map.of("id", "b", "text", "\u00A0đúng ")));
    invalid.put("prompt", " ");
    invalid.put("correctOptionId", "missing");
    content.put("questions", List.of(invalid));
    mvc.perform(put(path).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(content))).andExpect(status().isOk());
    var classroom = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Draft validation", "description", "", "level", "basic"));
    String deliveries = "/api/instructor/classes/" + classroom.path("id").asText() + "/quiz-deliveries";
    var delivery = Map.of("quizTemplateId", saved.path("id").asText(), "deliveryRequestId", UUID.randomUUID(),
        "recipientUserIds", List.of(UUID.randomUUID().toString()), "due", "2099-12-01");
    mvc.perform(post(deliveries).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(delivery))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors['questions[0].prompt']").exists())
        .andExpect(jsonPath("$.errors['questions[0].options[0].text']").value("các lựa chọn không được trùng nhau."))
        .andExpect(jsonPath("$.errors['questions[0].options[1].text']").value("các lựa chọn không được trùng nhau."))
        .andExpect(jsonPath("$.errors['questions[0].correctOptionId']").exists());
    assertFalse(getJson(library, teacher).get(0).path("locked").asBoolean());

    for (var points : List.of(0, 1.5, 21)) {
      invalid.put("points", points);
      mvc.perform(post(library).session(teacher).with(csrf()).contentType("application/json")
          .content(json.writeValueAsString(content))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors['questions[0].points']").value("điểm phải là số nguyên từ 1 đến 20."));
    }
    assertEquals(1, getJson(library, teacher).size());

    question.put("points", 20);
    question.put("correctOptionId", "b");
    content.put("questions", List.of(question));
    mvc.perform(put(path).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(content))).andExpect(status().isOk())
        .andExpect(jsonPath("$.questions[0].points").value(20));
    assertEquals("b", getJson(library, teacher).get(0).path("questions").get(0).path("correctOptionId").asText());
  }

  @Test
  void quizLibraryDraftsAreIndependentAndDeliveriesKeepSeparateScores() throws Exception {
    var admin = login("admin@algoventure.edu", "Admin@Test123");
    String ownerEmail = "quiz-library-owner@example.test";
    postJson("/api/admin/users", admin, Map.of("email", ownerEmail, "name", "Quiz author",
        "password", "Instructor@Test123", "role", "instructor", "status", "Active"));
    var teacher = login(ownerEmail, "Instructor@Test123");
    var otherTeacher = login("instructor@algoventure.edu", "Instructor@Test123");
    assertTrue(getJson("/api/instructor/state", teacher).path("classes").isEmpty());

    String library = "/api/instructor/quiz-templates";
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "", "points", 4);
    var content = Map.of("title", "Reusable quiz", "description", "", "questions", List.of(question));
    var draft = postJson(library, teacher, content);
    String templateId = draft.path("id").asText();
    assertFalse(draft.path("locked").asBoolean());
    assertEquals(draft, getJson(library, teacher).get(0));
    assertTrue(getJson(library, otherTeacher).isEmpty());
    fixtures.update("UPDATE quiz_templates SET questions = '[]' WHERE id = ?", templateId);
    assertTrue(getJson(library, teacher).get(0).path("questions").isEmpty());
    mvc.perform(post(library + "/" + templateId + "/duplicate").session(teacher).with(csrf()))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.questions").exists());
    assertEquals(1, getJson(library, teacher).size());
    var update = put(library + "/" + templateId).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(content));
    mvc.perform(update.session(otherTeacher)).andExpect(status().isNotFound());

    var a = postJson("/api/instructor/classes", teacher, Map.of("name", "Quiz room A", "description", "", "level", "basic"));
    var b = postJson("/api/instructor/classes", teacher, Map.of("name", "Quiz room B", "description", "", "level", "basic"));
    String classA = a.path("id").asText(), classB = b.path("id").asText();
    String email = "quiz-library-recipient@example.test";
    String token = learner(email), excluded = learner("quiz-library-excluded@example.test");
    for (var classroom : List.of(a, b)) {
      postJson("/api/learner/classes/join", token, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
      postJson("/api/learner/classes/join", excluded, Map.of("code", issueJoinCode(mvc, json, teacher, classroom.path("id").asText())));
    }
    String student = fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
    String classPath = "/api/instructor/classes/";
    var requestA = new HashMap<String, Object>(Map.of("quizTemplateId", templateId, "due", "2099-12-01",
        "recipientUserIds", List.of(student), "deliveryRequestId", UUID.randomUUID()));
    String deliveriesA = classPath + classA + "/quiz-deliveries";
    mvc.perform(post(deliveriesA).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(requestA))).andExpect(status().isBadRequest());
    assertFalse(getJson(library, teacher).get(0).path("locked").asBoolean());
    mvc.perform(update.session(teacher)).andExpect(status().isOk());

    var today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    var invalidDeadline = new HashMap<>(requestA);
    invalidDeadline.put("due", today.minusDays(1));
    mvc.perform(post(deliveriesA).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(invalidDeadline))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.due").exists());
    invalidDeadline.put("due", today);
    invalidDeadline.put("dueTime", "00:00");
    mvc.perform(post(deliveriesA).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(invalidDeadline))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.dueTime").exists());
    invalidDeadline.remove("due");
    mvc.perform(post(deliveriesA).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(invalidDeadline))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.due").exists());
    assertFalse(getJson(library, teacher).get(0).path("locked").asBoolean());
    assertEquals(0L, fixtures.scalar("SELECT COUNT(*) FROM quizzes WHERE class_id = ?", Long.class, classA));

    var quizA = postJson(deliveriesA, teacher, requestA);
    assertEquals(quizA.path("id"), postJson(deliveriesA, teacher, requestA).path("id"));
    var requestB = new HashMap<>(requestA);
    requestB.put("due", "2099-12-07");
    String deliveriesB = classPath + classB + "/quiz-deliveries";
    mvc.perform(post(deliveriesB).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(requestB))).andExpect(status().isConflict());
    requestB.put("deliveryRequestId", UUID.randomUUID());
    var quizB = postJson(deliveriesB, teacher, requestB);
    assertNotEquals(quizA.path("id"), quizB.path("id"));
    assertNotEquals(quizA.path("due"), quizB.path("due"));
    assertEquals(quizA.path("questions"), quizB.path("questions"));
    assertTrue(getJson(library, teacher).get(0).path("locked").asBoolean());
    mvc.perform(update.session(teacher)).andExpect(status().isConflict());

    String attemptsA = "/api/learner/assignments/" + quizA.path("id").asText() + "/attempts";
    String attemptsB = "/api/learner/assignments/" + quizB.path("id").asText() + "/attempts";
    mvc.perform(get(attemptsA).header("Authorization", excluded)).andExpect(status().isNotFound());
    var correct = quizAnswer(attemptsA, token, "q", "a");
    mvc.perform(post(attemptsA).header("Authorization", excluded).contentType("application/json")
        .content(json.writeValueAsString(correct))).andExpect(status().isNotFound());
    assertEquals(100, postJson(attemptsA, token, correct).path("scorePercent").asInt());
    assertTrue(getJson(attemptsB, token).isEmpty());
    var incorrect = quizAnswer(attemptsB, token, "q", "b");
    assertEquals(0, postJson(attemptsB, token, incorrect).path("scorePercent").asInt());
    assertEquals(100, getJson(attemptsA, token).get(0).path("scorePercent").asInt());
    assertEquals(0, getJson(attemptsB, token).get(0).path("scorePercent").asInt());
    var resultsA = getJson(classPath + classA + "/quizzes/" + quizA.path("id").asText() + "/results", teacher);
    var resultsB = getJson(classPath + classB + "/quizzes/" + quizB.path("id").asText() + "/results", teacher);
    assertEquals(1, resultsA.path("total").asInt());
    assertEquals(1, resultsB.path("total").asInt());
    assertNotEquals(resultsA.path("items"), resultsB.path("items"));
    var duplicate = postJson(library + "/" + templateId + "/duplicate", teacher, Map.of());
    var copyPath = classPath + classA + "/quizzes/" + quizA.path("id").asText() + "/copy-to-library";
    var copy = postJson(copyPath, teacher, Map.of());
    assertEquals(quizA.path("questions"), copy.path("questions"));
    assertEquals(copy.path("questions"), duplicate.path("questions"));
    fixtures.update("UPDATE quizzes SET questions = '[]' WHERE id = ?", quizA.path("id").asText());
    mvc.perform(post(copyPath).session(teacher).with(csrf()))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.questions").exists());
    assertEquals(3, getJson(library, teacher).size());

    String archivedTemplate = library + "/" + templateId;
    mvc.perform(delete(archivedTemplate).session(otherTeacher).with(csrf())).andExpect(status().isNotFound());
    mvc.perform(delete(archivedTemplate).session(teacher).with(csrf())).andExpect(status().isNoContent());
    mvc.perform(delete(archivedTemplate).session(teacher).with(csrf())).andExpect(status().isNoContent());
    mvc.perform(get(library).session(teacher)).andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')]", templateId).isEmpty());
    assertEquals(quizB.path("id"), postJson(deliveriesB, teacher, requestB).path("id"));
    requestB.put("deliveryRequestId", UUID.randomUUID());
    mvc.perform(post(deliveriesB).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(requestB))).andExpect(status().isNotFound());
    String archiveQuizB = "/api/instructor/quizzes/" + quizB.path("id").asText();
    mvc.perform(delete(archiveQuizB).session(otherTeacher).with(csrf())).andExpect(status().isNotFound());
    mvc.perform(delete(archiveQuizB).session(teacher).with(csrf())).andExpect(status().isConflict());
    mvc.perform(post("/api/instructor/assignments/{id}/close", quizB.path("id").asText())
        .session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("reason","Complete")))).andExpect(status().isNoContent());
    entityManager.flush();
    entityManager.clear();
    mvc.perform(delete(archiveQuizB).session(teacher).with(csrf())).andExpect(status().isNoContent());
    var archivedResult = getJson(classPath + classB + "/quizzes/" + quizB.path("id").asText() + "/results", teacher)
        .at("/items/0/quiz");
    assertEquals("ARCHIVED", archivedResult.path("reception").asText());
    assertEquals(resultsB.at("/items/0/quiz/statistics"), archivedResult.path("statistics"));
  }

  @Test
  void supplementalQuizDeliveryAddsOnlySelectedStudentsAndKeepsTheOriginalResult() throws Exception {
    var teacher = login("instructor@algoventure.edu", "Instructor@Test123");
    var room = postJson("/api/instructor/classes", teacher,
        Map.of("name", "Quiz additional recipients", "description", "", "level", "basic"));
    String classId = room.path("id").asText();
    var join = Map.of("code", issueJoinCode(mvc, json, teacher, room.path("id").asText()));
    String first = learner("quiz-first-recipient@example.test");
    String excluded = learner("quiz-excluded-recipient@example.test");
    String newcomer = learner("quiz-new-recipient@example.test");
    postJson("/api/learner/classes/join", first, join);
    postJson("/api/learner/classes/join", excluded, join);
    String firstId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-first-recipient@example.test'", String.class);
    String excludedId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-excluded-recipient@example.test'", String.class);
    String newcomerId = fixtures.scalar("SELECT id FROM app_users WHERE email='quiz-new-recipient@example.test'", String.class);
    var question = Map.of("id", "q", "prompt", "Pick A", "options",
        List.of(Map.of("id", "a", "text", "A"), Map.of("id", "b", "text", "B")),
        "correctOptionId", "a", "explanation", "", "points", 1);
    var publication = new HashMap<String, Object>(Map.of("classId", classId, "title", "Array assessment",
        "description", "", "status", "Published", "questions", List.of(question), "due", "2099-12-01",
        "dueTime", "21:30", "recipientUserIds", List.of(firstId), "publishRequestId", UUID.randomUUID()));
    var original = postJson("/api/instructor/quizzes", teacher, publication);
    String quizId = original.path("id").asText();
    assertEquals(1, instructorQuizRecipientCount(teacher, quizId).asInt(-1));
    String attemptPath = "/api/learner/assignments/" + quizId + "/attempts";
    var firstClaim = quizAnswer(attemptPath, first, "q", "a");
    var firstScore = postJson(attemptPath, first, firstClaim);
    assertEquals(100, firstScore.path("scorePercent").asInt());

    postJson("/api/learner/classes/join", newcomer, join);
    String rosterPath = "/api/learner/classes/" + classId + "/assignments";
    assertTrue(getJson(rosterPath, newcomer).isEmpty());
    String classPath = "/api/instructor/classes/" + classId;
    String recipients = classPath + "/quizzes/" + quizId + "/recipients";
    var options = new HashMap<String, Boolean>();
    getJson(recipients, teacher).forEach(row -> options.put(row.path("userId").asText(), row.path("alreadyReceived").asBoolean()));
    assertEquals(Map.of(firstId, true, excludedId, false, newcomerId, false), options);
    var admin = login("admin@algoventure.edu", "Admin@Test123");
    postJson("/api/admin/users", admin, Map.of("email", "quiz-other-teacher@example.test", "name", "Another teacher",
        "password", "Instructor@Test123", "role", "instructor"));
    var otherTeacher = login("quiz-other-teacher@example.test", "Instructor@Test123");
    mvc.perform(get(recipients).session(otherTeacher)).andExpect(status().isNotFound());
    mvc.perform(post(recipients).session(otherTeacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("recipientUserIds", List.of(newcomerId)))))
        .andExpect(status().isNotFound());
    mvc.perform(get(recipients).header("Authorization", first)).andExpect(status().isUnauthorized());
    mvc.perform(post(recipients).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("recipientUserIds", List.of())))).andExpect(status().isBadRequest());
    mvc.perform(delete("/api/learner/classes/" + classId).header("Authorization", excluded).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(post(recipients).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("recipientUserIds", List.of(newcomerId, excludedId)))))
        .andExpect(status().isConflict());
    assertTrue(getJson(rosterPath, newcomer).isEmpty());
    allowReturn(teacher, classId, excludedId);
    postJson("/api/learner/classes/join", excluded, join);

    var request = Map.of("recipientUserIds", List.of(newcomerId));
    var added = postJson(recipients, teacher, request);
    assertEquals(quizId, added.path("id").asText());
    assertEquals(2, added.path("recipientCount").asInt());
    assertEquals(original.path("due"), added.path("due"));
    assertEquals(original.path("dueTime"), added.path("dueTime"));
    assertEquals(2, instructorQuizRecipientCount(teacher, quizId).asInt(-1));
    assertEquals(added, postJson(recipients, teacher, request));
    assertEquals(2, instructorQuizRecipientCount(teacher, quizId).asInt(-1));
    assertEquals(added, postJson("/api/instructor/quizzes", teacher, publication));
    publication.put("recipientUserIds", List.of(firstId, newcomerId));
    mvc.perform(post("/api/instructor/quizzes").session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(publication))).andExpect(status().isConflict());

    assertEquals("2099-12-01T14:30:00Z", getJson(rosterPath, newcomer).get(0).path("dueAt").asText());
    assertTrue(getJson(rosterPath, excluded).isEmpty());
    mvc.perform(post(attemptPath).header("Authorization", excluded).contentType("application/json")
        .content(json.writeValueAsString(firstClaim))).andExpect(status().isNotFound());
    assertEquals(firstScore, getJson(attemptPath, first).get(0));

    String reports = classPath + "/quizzes/" + quizId + "/results";
    assertEquals(2, getJson(reports, teacher).path("total").asInt());
    assertEquals(1, getJson(reports + "/questions", teacher).path("latestSubmissions").asInt());
    var newClaim = quizAnswer(attemptPath, newcomer, "q", "b");
    assertEquals(0, postJson(attemptPath, newcomer, newClaim).path("scorePercent").asInt());
    assertEquals(2, getJson(reports + "/questions", teacher).path("latestSubmissions").asInt());
    mvc.perform(post(attemptPath).header("Authorization", newcomer).contentType("application/json")
        .content(json.writeValueAsString(firstClaim))).andExpect(status().isConflict());

    fixtures.update("UPDATE quizzes SET due = DATE '2000-01-01', due_time = NULL WHERE id=?", quizId);
    mvc.perform(get(recipients).session(teacher)).andExpect(status().isOk());
    mvc.perform(post(recipients).session(teacher).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("recipientUserIds", List.of(excludedId)))))
        .andExpect(status().isBadRequest());
    assertEquals(2, getJson(reports, teacher).path("total").asInt());
    String legacyId = store.id();
    fixtures.update("INSERT INTO quizzes(id,class_id,title,description,status,questions) VALUES (?,?,?,?,?,?)",
        legacyId, classId, "Legacy room quiz", "", "Published", original.path("questions").toString());
    assertEquals(0, instructorQuizRecipientCount(teacher, legacyId).asInt(-1));
    String legacyRecipients = classPath + "/quizzes/" + legacyId + "/recipients";
    mvc.perform(get(legacyRecipients).session(teacher)).andExpect(status().isOk());
    assertEquals(1, postJson(legacyRecipients, teacher, request).path("recipientCount").asInt());
    assertTrue(StreamSupport.stream(getJson(rosterPath, newcomer).spliterator(), false)
        .anyMatch(item -> legacyId.equals(item.path("id").asText())));
    assertTrue(StreamSupport.stream(getJson(rosterPath, excluded).spliterator(), false)
        .noneMatch(item -> legacyId.equals(item.path("id").asText())));
  }

  private JsonNode instructorQuizRecipientCount(MockHttpSession teacher, String quizId) throws Exception {
    var quizzes = getJson("/api/instructor/state", teacher).path("quizzes");
    return StreamSupport.stream(quizzes.spliterator(), false)
        .filter(quiz -> quizId.equals(quiz.path("id").asText()))
        .findFirst().orElseThrow().path("recipientCount");
  }

  private void assertNoGameProfiles(String studentEmail, String outsiderEmail) {
    assertEquals(0, fixtures.scalar("SELECT COUNT(*) FROM app_users WHERE email IN (?, ?) AND game_id IS NOT NULL",
        Integer.class, studentEmail, outsiderEmail));
  }
}
