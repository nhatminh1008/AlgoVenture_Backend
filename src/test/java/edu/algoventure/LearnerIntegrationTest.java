package edu.algoventure;
import edu.algoventure.dto.request.CompleteLessonRequest;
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
    var issuedCompletion = solveMatrix(selected, "matrix-transpose", assignmentId);
    var mapState = postJson("/api/game/me/completions", selected, issuedCompletion);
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
    var first = Map.of("clientAttemptId", UUID.randomUUID(), "lessonId", "matrix", "stage", 1, "assignmentId", assignmentId);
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

    mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", outsider)
        .param("lessonId", "matrix").param("assignmentId", assignmentId)).andExpect(status().isNotFound());

    for (int index = 0; index < ids.size(); index++) {
      var submission = solveMatrix(student, ids.get(index), assignmentId);
      var actions = submission.getActions();
      int thirdRound = actions.indexOf(new GameplayActionRequest("round", 2));
      submission.setActions(actions.subList(0, thirdRound));
      expectRejectedMatrixCompletion(student, submission);
      assertEquals(index, getJson(detailPath, student).path("completedLessonIds").size());
      assertEquals(0, fixtures.scalar("SELECT count(*) FROM accepted_attempts WHERE client_attempt_id=?",
          Integer.class, submission.getClientAttemptId().toString()));

      var incorrect = new ArrayList<>(actions);
      var last = incorrect.getLast();
      incorrect.set(incorrect.size() - 1, new GameplayActionRequest(last.action(), 126, last.target()));
      submission.setActions(incorrect);
      expectRejectedMatrixCompletion(student, submission);
      submission.setActions(actions);
      postJson(completePath, student, submission);
      postJson(completePath, student, submission);
      assertEquals(index + 1, getJson(detailPath, student).path("completedLessonIds").size());
    }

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

  private void expectRejectedMatrixCompletion(String token, CompleteLessonRequest submission) throws Exception {
    mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(submission))).andExpect(status().isBadRequest());
  }

  private CompleteLessonRequest solveMatrix(String token, String lesson, String assignment) throws Exception {
    var response = mvc.perform(post("/api/game/me/matrix-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("assignmentId", assignment))
        .andExpect(status().isCreated()).andReturn().getResponse();
    var challenge = json.readTree(response.getContentAsString());
    var boards = challenge.path("boards");
    assertEquals(3, boards.size());
    List<GameplayActionRequest> actions = new ArrayList<>();
    for (int round = 0; round < boards.size(); round++) {
      actions.add(new GameplayActionRequest("round", round));
      var board = boards.get(round);
      int rows = board.path("rows").asInt(), columns = board.path("columns").asInt();
      switch (board.path("phase").asText()) {
        case "locate" -> board.path("targets").forEach(cell ->
            actions.add(new GameplayActionRequest("select", cell.asInt())));
        case "place" -> {
          var holes = board.path("holes");
          for (int card = 0; card < holes.size(); card++)
            actions.add(new GameplayActionRequest("place", card, holes.get(card).asInt()));
        }
        case "traverse" -> traverseMatrix(lesson, board, rows, columns).forEach(cell ->
            actions.add(new GameplayActionRequest("select", cell)));
        default -> fail("Unexpected Matrix phase");
      }
    }
    return new CompleteLessonRequest(UUID.fromString(challenge.path("clientAttemptId").asText()), lesson, 1, assignment, actions);
  }

  private static List<Integer> traverseMatrix(String lesson, JsonNode board, int rows, int columns) {
    var order = new ArrayList<Integer>();
    if ("matrix-bfs".equals(lesson) || "matrix-dfs".equals(lesson)) {
      var walls = board.path("walls");
      var frontier = new ArrayDeque<Integer>();
      var visited = new HashSet<Integer>();
      frontier.add(0);
      boolean depthFirst = "matrix-dfs".equals(lesson);
      while (!frontier.isEmpty()) {
        int cell = frontier.removeFirst();
        if (!visited.add(cell)) continue;
        order.add(cell);
        if (cell == rows * columns - 1) break;
        int r = cell / columns, c = cell % columns;
        var neighbors = new ArrayList<Integer>(4);
        if (r > 0) neighbors.add(cell - columns);
        if (c + 1 < columns) neighbors.add(cell + 1);
        if (r + 1 < rows) neighbors.add(cell + columns);
        if (c > 0) neighbors.add(cell - 1);
        for (int next : depthFirst ? neighbors.reversed() : neighbors)
          if (!walls.get(next).asBoolean() && !visited.contains(next)) {
            if (depthFirst) frontier.addFirst(next);
            else frontier.addLast(next);
          }
      }
    } else if ("matrix-spiral".equals(lesson)) {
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
