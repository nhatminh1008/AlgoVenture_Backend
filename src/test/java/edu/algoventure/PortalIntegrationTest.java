package edu.algoventure;

import edu.algoventure.enums.ClassroomLevel;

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
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PortalIntegrationTest {
  @Autowired PersistenceFixture fixtures;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AccountService users;
  @Autowired PortalService store;
  @Autowired ClassroomService classrooms;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;

  @Test
  @org.springframework.test.annotation.DirtiesContext(
      methodMode = org.springframework.test.annotation.DirtiesContext.MethodMode.BEFORE_METHOD)
  void swaggerDocumentsApiAndSupportsCookieCsrfLogin() throws Exception {
    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    mvc.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.paths['/api/admin/users'].get").exists())
        .andExpect(jsonPath("$.paths['/api/auth/logout'].post").exists())
        .andExpect(jsonPath("$.paths['/api/auth/csrf'].get.parameters").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.LoginRequest.properties.email").exists())
        .andExpect(jsonPath("$.components.schemas.GameStateResponse.properties.lessonProgress").exists())
        .andExpect(jsonPath("$.components.schemas.GameTokenResponse.properties.userId.type").value("string"))
        .andExpect(jsonPath("$.paths['/api/game/me/learning-attempts/{attemptId}'].put.requestBody.content['application/json'].schema.oneOf.length()").value(2))
        .andExpect(jsonPath("$.components.securitySchemes.session.name").value("JSESSIONID"));
    mvc.perform(get("/swagger-ui/swagger-initializer.js"))
        .andExpect(status().isOk())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("X-XSRF-TOKEN")));
    var csrfResult = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
    var result =
        mvc.perform(
                post("/api/auth/login")
                    .cookie(csrfResult.getResponse().getCookie("XSRF-TOKEN"))
                    .header("X-XSRF-TOKEN", body(csrfResult).path("token").asText())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@algoventure.edu\",\"password\":\"Admin@Test123\"}"))
            .andExpect(status().isOk())
            .andReturn();
    var session = (MockHttpSession) result.getRequest().getSession(false);
    mvc.perform(get("/api/admin/users").session(session)).andExpect(status().isOk());
    var nextCsrf = mvc.perform(get("/api/auth/csrf").session(session)).andReturn();
    mvc.perform(
            post("/api/auth/logout")
                .session(session)
                .cookie(nextCsrf.getResponse().getCookie("XSRF-TOKEN"))
                .header("X-XSRF-TOKEN", body(nextCsrf).path("token").asText()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
  }

  MockHttpSession login(String role) throws Exception {
    String password = role.equals("admin") ? "Admin@Test123" : "Instructor@Test123";
    var result =
        mvc.perform(
                post("/api/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of("email", role + "@algoventure.edu", "password", password))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.password").doesNotExist())
            .andReturn();
    return (MockHttpSession) result.getRequest().getSession(false);
  }

  JsonNode body(org.springframework.test.web.servlet.MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }

  String classroom(MockHttpSession session, String name) throws Exception {
    return body(mvc.perform(
                post("/api/instructor/classes")
                    .session(session)
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "name",
                                name,
                                "description",
                                "",
                                "level",
                                "basic"))))
            .andExpect(status().isCreated())
            .andReturn())
        .path("id")
        .asText();
  }

  Map<String, Object> assignment(String cid, String status, List<String> lessons) {
    return Map.of(
        "classId",
        cid,
        "title",
        "Practice",
        "description",
        "",
        "status",
        status,
        "due",
        "2026-12-01",
        "lessonIds",
        lessons);
  }

  @Test
  void createsClassWithoutTopicColumnsAndLearnerCanJoinAndReadMixedChallengeSet() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    var classroom = body(mvc.perform(post("/api/admin/classes").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(Map.of(
                "name", "General classroom", "description", "", "level", "basic",
                "instructorId", users.byEmail("instructor@algoventure.edu").id()))))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.topicId").doesNotExist())
        .andExpect(jsonPath("$.topicIds").doesNotExist()).andReturn());
    String classId = classroom.path("id").asText();
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
        + "WHERE table_schema=current_schema() AND table_name='classrooms' AND column_name IN ('topic_id', 'topic_ids')",
        Integer.class));

    String email = "mixed-classroom-learner@example.test";
    createActiveUser(admin, email, "learner");
    String learner = gameLoginToken(json.writeValueAsString(Map.of("email", email, "password", "ApiTest@12345")));
    mvc.perform(post("/api/learner/classes/join").header("Authorization", learner).contentType("application/json")
        .content(json.writeValueAsString(Map.of("code", classroom.path("inviteCode").asText()))))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(classId));

    var lessons = List.of("tree-dfs", "stack-push", "bubble");
    var published = body(mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(assignment(classId, "Active", lessons))))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("Active")).andReturn());
    assertEquals(json.valueToTree(lessons), published.path("lessonIds"));
    var received = body(mvc.perform(get("/api/learner/assignments/" + published.path("id").asText())
        .header("Authorization", learner)).andExpect(status().isOk()).andReturn());
    assertEquals(json.valueToTree(lessons), received.path("lessonIds"));
    for (var invalid : List.of(List.of("stack-push", "stack-push"), List.of("stack-push", "unknown-lesson"))) {
      mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf()).contentType("application/json")
              .content(json.writeValueAsString(assignment(classId, "Draft", invalid))))
          .andExpect(status().isBadRequest());
    }

    mvc.perform(put("/api/instructor/classes/" + classId).session(instructor).with(csrf())
            .contentType("application/json")
            .content("""
                {"name":"Renamed classroom","description":"","level":"basic"}
                """))
        .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Renamed classroom"));
  }

  @Test
  void curriculumReturnsTheDatabaseAlgorithmsUnderTheSixGameTopics() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    var topics = body(mvc.perform(get("/api/admin/curriculum").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.contains("array", "linked", "stack", "queue", "tree", "graph")))
        .andExpect(jsonPath("$[*].label").value(org.hamcrest.Matchers.contains("Array", "Linked List", "Stack", "Queue", "Tree", "Graph")))
        .andReturn());
    Map<String, List<String>> byTopic = new LinkedHashMap<>();
    topics.forEach(topic -> {
      List<String> ids = new ArrayList<>();
      topic.path("lessons").forEach(lesson -> ids.add(lesson.get(0).asText()));
      byTopic.put(topic.path("id").asText(), ids);
    });
    assertEquals(List.of("linear", "binary", "bubble", "selection", "insertion", "merge", "quick",
        "matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs"), byTopic.get("array"));
    assertEquals(34, byTopic.values().stream().mapToInt(List::size).sum());
    assertEquals(34, byTopic.values().stream().flatMap(List::stream).distinct().count());
    byTopic.forEach((topicId, ids) -> assertEquals(new HashSet<>(ids), new HashSet<>(jdbc.queryForList(
        "SELECT id FROM algorithms WHERE topic_id=? AND status <> 'Retired'", String.class, topicId))));
    mvc.perform(get("/api/admin/curriculum").session(instructor)).andExpect(status().isForbidden());
    assertEquals(topics, body(mvc.perform(get("/api/instructor/curriculum").session(instructor))
        .andExpect(status().isOk()).andReturn()));
  }

  @Test
  void adminCanReassignClassAndManageItsMembers() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String classId = classroom(instructor, "Admin API check");
    String membersPath = "/api/admin/classes/" + classId + "/members";
    String instructorPath = "/api/admin/classes/" + classId + "/instructor";
    String learnerId = createActiveUser(admin, "membership.learner@example.test", "learner");
    String nextInstructorId = createActiveUser(admin, "membership.instructor@example.test", "instructor");

    mvc.perform(put(instructorPath).session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("instructorId", learnerId))))
        .andExpect(status().isBadRequest());
    mvc.perform(put(instructorPath).session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("instructorId", nextInstructorId))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')].instructorId", classId)
            .value(org.hamcrest.Matchers.contains(nextInstructorId)));
    mvc.perform(get("/api/admin/classes").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')].instructorId", classId)
            .value(org.hamcrest.Matchers.contains(nextInstructorId)));

    mvc.perform(post(membersPath).session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("userId", learnerId))))
        .andExpect(status().isCreated());
    mvc.perform(get(membersPath).session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(learnerId));
    mvc.perform(delete(membersPath + "/" + learnerId).session(admin).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get(membersPath).session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    mvc.perform(delete(membersPath + "/" + learnerId).session(admin).with(csrf()))
        .andExpect(status().isNotFound());
  }

  @Test
  void adminProfileAndCatalogUpdatesAreVisibleThroughReadEndpoints() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    mvc.perform(put("/api/admin/me/profile").session(admin).with(csrf()).contentType("application/json")
            .content("""
                {"email":"admin@algoventure.edu","name":"API Admin","dateOfBirth":"1990-01-02",
                 "phone":"0901234567","address":"Hanoi"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dateOfBirth").value("1990-01-02"));
    mvc.perform(get("/api/auth/me").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("API Admin"));
    mvc.perform(put("/api/admin/algorithms/bubble").session(admin).with(csrf()).contentType("application/json")
            .content("""
                {"name":"Bubble API","difficulty":"Easy","status":"Published",
                 "config":{"timeLimit":300,"starThresholds":[100,200,300],"hintsAllowed":true,"prerequisites":[]}}
                """))
        .andExpect(status().isOk());
    mvc.perform(get("/api/admin/algorithms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'bubble')].name")
            .value(org.hamcrest.Matchers.contains("Bubble API")));
    mvc.perform(get("/api/admin/features").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'leaderboard')]").isNotEmpty());
    mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.counts.users").isNumber());
    mvc.perform(get("/api/instructor/curriculum").session(instructor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].lessons").isArray());
  }

  private String createActiveUser(MockHttpSession admin, String email, String role) throws Exception {
    var request = Map.of("email", email, "name", "API Test", "role", role,
        "status", "Active", "password", "ApiTest@12345");
    return body(mvc.perform(post("/api/admin/users").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isCreated()).andReturn()).path("id").asText();
  }

  @Test
  void assignmentConfigsRoundTripValidateAndFreezeOnPublish() throws Exception {
    var session=login("instructor");
    String cid=classroom(session,"Custom Sorting");
    var payload=new LinkedHashMap<String,Object>(assignment(cid,"Draft",List.of("bubble","selection")));
    payload.put("lessonConfigs",Map.of("bubble",Map.of("input",List.of(3,-1,3,2),"timeLimitSeconds",90,"difficulty","medium")));
    var result=mvc.perform(post("/api/instructor/assignments").session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.lessonConfigs.bubble.input[1]").value(-1)).andExpect(jsonPath("$.lessonConfigs.bubble.timeLimitSeconds").value(90)).andReturn();
    String id=body(result).path("id").asText();
    payload.put("lessonConfigs",Map.of("quick",Map.of("input",List.of(3,2))));
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
    payload.put("lessonConfigs",Map.of("bubble",Map.of("input",List.of(100,2),"timeLimitSeconds",29)));
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
    payload.put("lessonConfigs",Map.of("bubble",Map.of("input",List.of(3,2),"timeLimitSeconds",90,"difficulty","easy")));
    payload.put("status","Active");
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isOk());
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
  }

  @Test
  void savesTimeAndDifficultyForSelectedLessonsAcrossAllTopics() throws Exception {
    var instructor = login("instructor");
    String classId = classroom(instructor, "Configure all topics");
    var lessons = List.of("linear", "matrix-spiral", "linked-list", "stack-push", "queue-enqueue", "tree-basics", "graph-basics");
    var configs = new LinkedHashMap<String, Object>();
    for (int i = 0; i < lessons.size(); i++) {
      configs.put(lessons.get(i), Map.of("timeLimitSeconds", 60 + i, "difficulty", "medium"));
    }
    var request = new LinkedHashMap<>(assignment(classId, "Active", lessons));
    request.put("lessonConfigs", configs);
    var saved = body(mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isCreated()).andReturn());
    var savedConfigs = saved.path("lessonConfigs");
    assertEquals(lessons.size(), savedConfigs.size());
    for (int i = 0; i < lessons.size(); i++) {
      var config = savedConfigs.path(lessons.get(i));
      assertEquals(60 + i, config.path("timeLimitSeconds").asInt());
      assertEquals("medium", config.path("difficulty").asText());
    }
    configs.put("graph-basics", Map.of("input", List.of(1, 2), "difficulty", "medium"));
    mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void authenticationRolesCsrfAndLogout() throws Exception {
    mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/auth/login").contentType("application/json").content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"admin@algoventure.edu\",\"password\":\"incorrect\"}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Mật khẩu không đúng."));
    var instructor = login("instructor");
    mvc.perform(get("/api/admin/users").session(instructor)).andExpect(status().isForbidden());
    var admin = login("admin");
    mvc.perform(get("/api/instructor/state").session(admin)).andExpect(status().isForbidden());
    mvc.perform(get("/api/auth/me").session(instructor))
        .andExpect(jsonPath("$.role").value("instructor"));
    mvc.perform(post("/api/auth/logout").session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    assertTrue(instructor.isInvalid());
  }

  @Test
  void classValidationPersistenceAndOwnership() throws Exception {
    var instructor = login("instructor");
    String cid = classroom(instructor, "Sorting Class");
    mvc.perform(get("/api/instructor/state").session(instructor))
        .andExpect(jsonPath("$.classes[0].id").value(cid))
        .andExpect(jsonPath("$.students").isEmpty());
    mvc.perform(
            post("/api/instructor/assignments")
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(assignment(cid, "Draft", List.of("unknown-lesson")))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/api/instructor/classes/unknown")
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"New\",\"description\":\"\",\"topicId\":\"sorting\",\"level\":\"basic\"}"))
        .andExpect(status().isNotFound());
    String second = store.id();
    fixtures
        .update(
            "INSERT INTO app_users(id,email,name,password_hash,role,status) SELECT"
                + " ?,?,?,password_hash,role,status FROM app_users WHERE"
                + " email='instructor@algoventure.edu'",
            second,
            "other@example.com",
            "Other");
    String otherClass =
        classrooms
            .save(second, null, new SaveClassroomRequest("Private", "", ClassroomLevel.BASIC))
            .getId();
    mvc.perform(
            post("/api/instructor/assignments")
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(
                    json.writeValueAsString(assignment(otherClass, "Draft", List.of("bubble")))))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/instructor/classes/" + otherClass + "/materials").session(instructor))
        .andExpect(status().isNotFound());
  }

  @Test
  void duplicateClassNamesAreRejected() throws Exception {
    var instructor = login("instructor");
    classroom(instructor, "Sorting Class");
    mvc.perform(
            post("/api/instructor/classes")
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\" sorting class"
                        + " \",\"description\":\"\",\"topicId\":\"sorting\",\"level\":\"basic\"}"))
        .andExpect(status().isConflict());
  }

  @Test
  void publicationIsImmutableAndClassCanBeRenamed() throws Exception {
    var instructor = login("instructor");
    String cid = classroom(instructor, "Assignments");
    String aid =
        body(mvc.perform(
                    post("/api/instructor/assignments")
                        .session(instructor)
                        .with(csrf())
                        .contentType("application/json")
                        .content(
                            json.writeValueAsString(assignment(cid, "Active", List.of("bubble")))))
                .andExpect(status().isCreated())
                .andReturn())
            .path("id")
            .asText();
    mvc.perform(
            put("/api/instructor/assignments/" + aid)
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(assignment(cid, "Draft", List.of("selection")))))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/api/instructor/classes/" + cid)
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Updated Assignments\",\"description\":\"\",\"level\":\"basic\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated Assignments"));
  }

  @Test
  void materialUploadDownloadAndQuizReferences() throws Exception {
    var instructor = login("instructor");
    String cid = classroom(instructor, "Quizzes");
    mvc.perform(put("/api/instructor/classes/" + cid).session(instructor).with(csrf())
            .contentType("application/json")
            .content("""
                {"name":"Updated Quizzes","description":"Course materials","topicId":"sorting","level":"basic"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Updated Quizzes"));
    var file = new MockMultipartFile("file", "notes.txt", "text/plain", "Lesson notes".getBytes());
    String mid =
        body(mvc.perform(
                    multipart("/api/instructor/classes/" + cid + "/materials")
                        .file(file)
                        .param("title", "Notes")
                        .param("description", "")
                        .session(instructor)
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andReturn())
            .path("id")
            .asText();
    String materialsPath = "/api/instructor/classes/" + cid + "/materials";
    mvc.perform(get(materialsPath).session(instructor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(mid));
    String unusedId = body(mvc.perform(multipart(materialsPath)
            .file(new MockMultipartFile("file", "extra.txt", "text/plain", "Extra notes".getBytes()))
            .param("title", "Extra").session(instructor).with(csrf()))
        .andExpect(status().isCreated()).andReturn()).path("id").asText();
    mvc.perform(delete(materialsPath + "/" + unusedId).session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get(materialsPath).session(instructor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1));
    mvc.perform(
            get("/api/instructor/classes/" + cid + "/materials/" + mid + "/download")
                .session(instructor))
        .andExpect(status().isOk())
        .andExpect(content().bytes("Lesson notes".getBytes()));
    var question =
        Map.of(
            "id",
            "q1",
            "prompt",
            "What is compared?",
            "options",
            List.of(Map.of("id", "a", "text", "Neighbors"), Map.of("id", "b", "text", "Ends")),
            "correctOptionId",
            "a",
            "explanation",
            "Adjacent items",
            "points",
            3);
    var quiz =
        Map.of(
            "classId",
            cid,
            "title",
            "Quiz",
            "description",
            "",
            "status",
            "Published",
            "questions",
            List.of(question),
            "materialIds",
            List.of(mid));
    var draft = new LinkedHashMap<>(quiz);
    draft.put("status", "Draft");
    String draftId = body(mvc.perform(post("/api/instructor/quizzes").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(draft)))
        .andExpect(status().isCreated()).andReturn()).path("id").asText();
    draft.put("title", "Updated draft");
    String draftPath = "/api/instructor/quizzes/" + draftId;
    mvc.perform(put(draftPath).session(instructor).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(draft)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("Updated draft"));
    mvc.perform(delete(draftPath).session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    String qid =
        body(mvc.perform(
                    post("/api/instructor/quizzes")
                        .session(instructor)
                        .with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(quiz)))
                .andExpect(status().isCreated())
                .andReturn())
            .path("id")
            .asText();
    mvc.perform(
            delete("/api/instructor/classes/" + cid + "/materials/" + mid)
                .session(instructor)
                .with(csrf()))
        .andExpect(status().isBadRequest());
    mvc.perform(delete("/api/instructor/quizzes/" + qid).session(instructor).with(csrf()))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/api/instructor/quizzes/" + qid)
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(quiz)))
        .andExpect(status().isBadRequest());
    mvc.perform(
            multipart("/api/instructor/classes/" + cid + "/materials")
                .file(new MockMultipartFile("file", "evil.html", "text/html", "bad".getBytes()))
                .param("title", "Bad")
                .session(instructor)
                .with(csrf()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void invalidQuizzesAreRejectedByServer() throws Exception {
    var instructor = login("instructor");
    String cid = classroom(instructor, "Invalid quizzes");
    for (var questions :
        List.of(
            List.of(),
            List.of(
                Map.of(
                    "id",
                    "q",
                    "prompt",
                    "Question",
                    "options",
                    List.of(Map.of("id", "a", "text", "Same"), Map.of("id", "b", "text", "same")),
                    "correctOptionId",
                    "a",
                    "explanation",
                    "",
                    "points",
                    1)))) {
      mvc.perform(
              post("/api/instructor/quizzes")
                  .session(instructor)
                  .with(csrf())
                  .contentType("application/json")
                  .content(
                      json.writeValueAsString(
                          Map.of(
                              "classId",
                              cid,
                              "title",
                              "Invalid",
                              "description",
                              "",
                              "status",
                              "Published",
                              "questions",
                              questions,
                              "materialIds",
                              List.of()))))
          .andExpect(status().isBadRequest());
    }
  }

  @Test
  void adminCreatesAccountsEnrollsLearnersAndProtectsLastAdmin() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String cid = classroom(instructor, "Enrollment");
    String uid =
        body(mvc.perform(
                    post("/api/admin/users")
                        .session(admin)
                        .with(csrf())
                        .contentType("application/json")
                        .content(
                            "{\"email\":\"learner@example.com\",\"name\":\"Learner\",\"role\":\"learner\",\"status\":\"Active\",\"password\":\"Learner@Test123\"}"))
                .andExpect(status().isCreated())
                .andReturn())
            .path("id")
            .asText();
    mvc.perform(
            post("/api/admin/classes/" + cid + "/members")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("userId", uid))))
        .andExpect(status().isCreated());
    mvc.perform(get("/api/instructor/state").session(instructor))
        .andExpect(jsonPath("$.students[0].email").value("learner@example.com"))
        .andExpect(jsonPath("$.students[0].score").doesNotExist());
    String adminId = users.byEmail("admin@algoventure.edu").id();
    mvc.perform(
            put("/api/admin/users/" + adminId)
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"name\":\"Admin\",\"role\":\"admin\",\"status\":\"Suspended\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/admin/export").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.users[0].password_hash").doesNotExist());
  }

  @Test
  void adminCanEditOwnProfileButCannotChangeOwnRoleOrStatus() throws Exception {
    var admin = login("admin");
    String adminId = users.byEmail("admin@algoventure.edu").id();
    var otherAdmin = mvc.perform(post("/api/admin/users").session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"email":"other.admin@example.test","name":"Other Admin","role":"admin",
             "status":"Active","password":"OtherAdmin@Test123"}
            """)).andExpect(status().isCreated()).andReturn();
    String otherAdminId = body(otherAdmin).path("id").asText();

    mvc.perform(put("/api/admin/users/{id}", adminId).session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"name":"Admin","role":"admin","status":"Suspended"}
            """)).andExpect(status().isBadRequest());
    mvc.perform(put("/api/admin/users/{id}", adminId).session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"name":"Admin","role":"learner","status":"Active"}
            """)).andExpect(status().isBadRequest());
    mvc.perform(delete("/api/admin/users/{id}", adminId).session(admin).with(csrf()))
        .andExpect(status().isBadRequest());

    mvc.perform(put("/api/admin/me/profile").session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"email":"admin@algoventure.edu","name":"Updated Admin","dateOfBirth":"1990-05-12",
             "phone":"+84 912 345 678","address":"Hồ Chí Minh"}
            """)).andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Updated Admin"))
        .andExpect(jsonPath("$.dateOfBirth").value("1990-05-12"))
        .andExpect(jsonPath("$.phone").value("+84 912 345 678"))
        .andExpect(jsonPath("$.address").value("Hồ Chí Minh"))
        .andExpect(jsonPath("$.role").value("admin"))
        .andExpect(jsonPath("$.status").value("Active"));
    mvc.perform(put("/api/admin/users/{id}", otherAdminId).session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"name":"Other Admin","role":"admin","status":"Suspended"}
            """)).andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("Suspended"));
  }

  @Test
  void adminManagesOptionalProfileFieldsAndSeesAccountAudit() throws Exception {
    var admin = login("admin");
    var adminId = users.byEmail("admin@algoventure.edu").id();
    var created = body(mvc.perform(post("/api/admin/users").session(admin).with(csrf())
        .contentType("application/json").content("""
            {"email":"audit.profile@example.test","name":"Profile Audit","role":"learner",
             "status":"Active","password":"Profile@Test123",
             "profile":{"dateOfBirth":"1990-05-12","phone":"+84 912 345 678","address":"Initial address"}}
            """)).andExpect(status().isCreated()).andReturn());
    var id = created.path("id").asText();
    assertEquals("1990-05-12", created.path("dateOfBirth").asText());
    assertEquals("+84 912 345 678", created.path("phone").asText());
    assertEquals("Initial address", created.path("address").asText());
    mvc.perform(put("/api/admin/users/{id}", id).session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"name":"Profile Audit","role":"learner","status":"Suspended"}
            """)).andExpect(status().isOk())
        .andExpect(jsonPath("$.phone").value("+84 912 345 678"));
    mvc.perform(put("/api/admin/users/{id}", id).session(admin).with(csrf())
        .contentType("application/json").content("""
            {"name":"Profile Audit","role":"learner","status":"Suspended",
             "profile":{"dateOfBirth":"1990-05-12","phone":null,"address":"Updated address"}}
            """)).andExpect(status().isOk())
        .andExpect(jsonPath("$.phone").doesNotExist())
        .andExpect(jsonPath("$.address").value("Updated address"));

    var analytics = body(mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(status().isOk()).andReturn());
    var changes = new ArrayList<JsonNode>();
    analytics.path("logs").forEach(log -> {
      if (id.equals(log.path("targetAccountId").asText())) changes.add(log);
    });
    assertEquals(3, changes.size());
    assertTrue(changes.stream().anyMatch(log -> log.path("action").asText().equals("user.create")));
    assertTrue(changes.stream().anyMatch(log -> log.path("changedFields").toString().equals("[\"status\"]")));
    var profileLog = changes.stream().filter(log -> log.path("changedFields").toString()
        .equals("[\"phone\",\"address\"]")).findFirst().orElseThrow();
    assertEquals(adminId, profileLog.path("actorId").asText());
    assertEquals("admin@algoventure.edu", profileLog.path("actorEmail").asText());
    assertEquals("audit.profile@example.test", profileLog.path("targetAccountEmail").asText());
    assertFalse(analytics.toString().contains("Updated address"));
    assertFalse(analytics.toString().contains("Profile@Test123"));
  }

  @Test
  void suspendedAccountLosesExistingSession() throws Exception {
    var instructor = login("instructor");
    var admin = login("admin");
    String id = users.byEmail("instructor@algoventure.edu").id();
    mvc.perform(
            put("/api/admin/users/" + id)
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Instructor\",\"role\":\"instructor\",\"status\":\"Suspended\"}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/instructor/state").session(instructor))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void adminSoftDeletesUserByChangingStatusToDeactive() throws Exception {
    var admin = login("admin");
    var created = mvc.perform(
            post("/api/admin/users")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"deactivate.learner@example.test\",\"name\":\"Learner\",\"role\":\"learner\",\"status\":\"Active\",\"password\":\"Learner@Test123\"}"))
        .andExpect(status().isCreated())
        .andReturn();
    String userId = body(created).path("id").asText();

    mvc.perform(delete("/api/admin/users/" + userId).session(admin).with(csrf()))
        .andExpect(status().isNoContent());
    assertEquals("Deactive", users.byId(userId).status());
    assertTrue(users.all().stream().anyMatch(user -> user.id().equals(userId)));

    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"deactivate.learner@example.test\",\"password\":\"Learner@Test123\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"))
        .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor."));
  }

  @ParameterizedTest
  @ValueSource(strings = {"Suspended", "Deactive"})
  void lockingRevokesPortalSessionsAndGameTokensEvenAfterReactivation(String lockedStatus) throws Exception {
    var admin = login("admin");
    String email = "revocation." + lockedStatus.toLowerCase(Locale.ROOT) + "@example.test";
    String password = "Learner@Test123";
    String credentials = json.writeValueAsString(Map.of("email", email, "password", password));
    var registration = body(mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", email, "password", password, "fullName", "Learner"))))
        .andExpect(status().isCreated()).andReturn());
    String id = registration.path("userId").asText();
    String oldToken = "Bearer " + registration.path("token").asText();
    var sessionDuringLock = learnerPortalSession(credentials);
    var sessionUntilReactivation = learnerPortalSession(credentials);

    mvc.perform(get("/api/auth/me").session(sessionDuringLock)).andExpect(status().isOk())
        .andExpect(jsonPath("$.authVersion").doesNotExist());
    mvc.perform(get("/api/game/me/state").header("Authorization", oldToken)).andExpect(status().isOk());

    changeLearnerStatus(admin, id, lockedStatus);
    var portalAccess = mvc.perform(get("/api/auth/me").session(sessionDuringLock)).andExpect(status().isUnauthorized());
    var gameAccess = mvc.perform(get("/api/game/lesson-rules").header("Authorization", oldToken)).andExpect(status().isForbidden());
    mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(credentials))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(credentials))
        .andExpect(status().isForbidden());
    if ("Deactive".equals(lockedStatus)) {
      portalAccess.andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"))
          .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor."));
      gameAccess.andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"))
          .andExpect(jsonPath("$.message").value("Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor."));
    } else {
      portalAccess.andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
      gameAccess.andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    }

    changeLearnerStatus(admin, id, "Active");
    mvc.perform(get("/api/auth/me").session(sessionUntilReactivation)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").header("Authorization", oldToken)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes").header("Authorization", oldToken)).andExpect(status().isUnauthorized());

    var newSession = learnerPortalSession(credentials);
    String newToken = "Bearer " + body(mvc.perform(post("/api/game/auth/login")
        .contentType("application/json").content(credentials)).andExpect(status().isOk()).andReturn())
        .path("token").asText();
    mvc.perform(get("/api/auth/me").session(newSession)).andExpect(status().isOk());
    mvc.perform(get("/api/game/me/state").header("Authorization", newToken)).andExpect(status().isOk());
    mvc.perform(get("/api/learner/classes").header("Authorization", newToken)).andExpect(status().isOk());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void credentialsIssuedWhileLockIsUncommittedAreRevokedWhenItCommits() throws Exception {
    var admin = login("admin");
    String email = "lock-race-" + UUID.randomUUID() + "@example.test";
    String password = "Learner@Test123";
    String credentials = json.writeValueAsString(Map.of("email", email, "password", password));
    var registration = body(mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", email, "password", password, "fullName", "Learner"))))
        .andExpect(status().isCreated()).andReturn());
    String id = registration.path("userId").asText();
    var lockWritten = new CountDownLatch(1);
    var allowCommit = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var lock = executor.submit(() -> transaction.executeWithoutResult(ignored -> {
        try {
          changeLearnerStatus(admin, id, "Suspended");
          lockWritten.countDown();
          assertTrue(allowCommit.await(20, TimeUnit.SECONDS), "Lock commit gate timed out");
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      }));
      MockHttpSession overlappingSession;
      String overlappingToken;
      try {
        assertTrue(lockWritten.await(10, TimeUnit.SECONDS), "Lock update did not reach PostgreSQL");
        // Separate HTTP requests see the last committed version while the row update is uncommitted.
        overlappingSession = learnerPortalSession(credentials);
        overlappingToken = gameLoginToken(credentials);
      } finally {
        allowCommit.countDown();
      }
      lock.get(10, TimeUnit.SECONDS);
      mvc.perform(get("/api/game/me/state").header("Authorization", overlappingToken)).andExpect(status().isForbidden());
      mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(credentials))
          .andExpect(status().isForbidden());
      mvc.perform(post("/api/game/auth/login").contentType("application/json").content(credentials))
          .andExpect(status().isForbidden());
      changeLearnerStatus(admin, id, "Active");
      mvc.perform(get("/api/auth/me").session(overlappingSession)).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/game/me/state").header("Authorization", overlappingToken)).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/auth/me").session(learnerPortalSession(credentials))).andExpect(status().isOk());
      mvc.perform(get("/api/game/me/state").header("Authorization", gameLoginToken(credentials))).andExpect(status().isOk());
    } finally {
      transaction.executeWithoutResult(ignored -> {
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", id);
        jdbc.update("DELETE FROM app_users WHERE id=?", id);
      });
    }
  }

  private String gameLoginToken(String credentials) throws Exception {
    return "Bearer " + body(mvc.perform(post("/api/game/auth/login").contentType("application/json").content(credentials))
        .andExpect(status().isOk()).andReturn()).path("token").asText();
  }

  private MockHttpSession learnerPortalSession(String credentials) throws Exception {
    return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
        .contentType("application/json").content(credentials)).andExpect(status().isOk()).andReturn()
        .getRequest().getSession(false);
  }

  private void changeLearnerStatus(MockHttpSession admin, String id, String accountStatus) throws Exception {
    mvc.perform(put("/api/admin/users/" + id).session(admin).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("name", "Learner", "role", "learner", "status", accountStatus))))
        .andExpect(status().isOk());
  }

  @Test
  void adminAndInstructorCanUpdatePermittedPersonalProfiles() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");

    mvc.perform(
            put("/api/instructor/me/profile")
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"instructor@algoventure.edu\",\"name\":\"Updated Instructor\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Updated Instructor"));

    var created = mvc.perform(
            post("/api/admin/users")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"profile.learner@example.test\",\"name\":\"Learner\",\"role\":\"learner\",\"status\":\"Active\",\"password\":\"Learner@Test123\"}"))
        .andExpect(status().isCreated())
        .andReturn();
    String learnerId = body(created).path("id").asText();

    mvc.perform(
            put("/api/admin/learners/" + learnerId + "/profile")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"profile.learner.updated@example.test\",\"name\":\"Updated Learner\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("profile.learner.updated@example.test"))
        .andExpect(jsonPath("$.name").value("Updated Learner"));
  }

  @Test
  void adminSettingsAreIsolatedByRoleAndCsrfAndValidateBeforeSaving() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String credentials = json.writeValueAsString(Map.of("email", "settings-learner@example.test",
        "password", "Learner@Test123"));
    var learnerRegistration = body(mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", "settings-learner@example.test",
            "password", "Learner@Test123", "fullName", "Settings learner"))))
        .andExpect(status().isCreated()).andReturn());
    String bearer = "Bearer " + learnerRegistration.path("token").asText();
    var learner = learnerPortalSession(credentials);
    String path = "/api/admin/settings";
    var before = body(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn());
    String valid = "{\"platformName\":\"  AlgoVenture QA  \",\"maintenance\":true}";

    mvc.perform(get(path)).andExpect(status().isUnauthorized());
    mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").session(learner)).andExpect(status().isUnauthorized());
    for (var session : List.of(instructor, learner)) {
      mvc.perform(get(path).session(session)).andExpect(status().isForbidden());
      mvc.perform(put(path).session(session).with(csrf()).contentType("application/json").content(valid))
          .andExpect(status().isForbidden());
    }
    mvc.perform(put(path).session(admin).contentType("application/json").content(valid)).andExpect(status().isForbidden());
    assertEquals(before, body(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn()));

    var saved = body(mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json").content(valid))
        .andExpect(status().isOk()).andReturn());
    assertEquals("AlgoVenture QA", saved.path("platformName").asText());
    assertTrue(saved.path("maintenance").asBoolean());
    var invalid = json.writeValueAsString(Map.of("platformName", " ", "maintenance", false));
    mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json").content(invalid))
        .andExpect(status().isBadRequest());
    assertEquals(saved, body(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn()));
    var exported = body(mvc.perform(get("/api/admin/export").session(admin)).andExpect(status().isOk()).andReturn());
    assertEquals(saved, exported.path("settings"));
  }

  @Test
  void learnerOwnProfileUpdatesGameDisplayName() throws Exception {
    String credentials = json.writeValueAsString(Map.of("email", "profile-game@example.test", "password", "Learner@Test123"));
    var registration = body(mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", "profile-game@example.test", "password", "Learner@Test123",
            "fullName", "Original name")))).andExpect(status().isCreated()).andReturn());
    var session = learnerPortalSession(credentials);
    mvc.perform(put("/api/profile").session(session).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", "profile-game@example.test", "name", "Personal name",
            "displayName", "Unity profile", "role", "admin", "status", "Deactive"))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("learner"))
        .andExpect(jsonPath("$.status").value("Active")).andExpect(jsonPath("$.displayName").value("Unity profile"));
    mvc.perform(get("/api/game/me/state").header("Authorization", "Bearer " + registration.path("token").asText()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.profile.name").value("Unity profile"));
  }

  @Test
  void publicGameRulesTrackAdminPublication() throws Exception {
    var admin = login("admin");
    for (String publication : List.of("Unpublished", "Publish")) {
      mvc.perform(put("/api/admin/algorithms/bubble").session(admin).with(csrf())
          .contentType("application/json").content(json.writeValueAsString(Map.of(
              "name", "Bubble", "difficulty", "Easy", "status", publication, "config", Map.of(
                  "timeLimit", 300, "starThresholds", List.of(100, 200, 300),
                  "hintsAllowed", true, "prerequisites", List.of())))))
          .andExpect(status().isOk());
      var rules = body(mvc.perform(get("/api/game/lesson-rules")).andExpect(status().isOk())
          .andExpect(header().string("Cache-Control", "no-store")).andReturn());
      assertTrue(rules.isArray());
      var bubble = java.util.stream.StreamSupport.stream(rules.spliterator(), false)
          .filter(rule -> "bubble".equals(rule.path("id").asText())).findFirst().orElseThrow();
      assertTrue(bubble.path("published").isBoolean());
      assertEquals("Publish".equals(publication), bubble.path("published").asBoolean());
      assertEquals("Bubble", bubble.path("name").asText());
      assertEquals("Easy", bubble.path("difficulty").asText());
    }
  }

  @Test
  void leaderboardToggleThroughAdminIsReflectedInTheGameWithoutClearingHistory() throws Exception {
    var admin = login("admin");
    var registration = body(mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", "feature-learner@example.test", "password", "Learner@Test123",
            "fullName", "Feature learner")))).andExpect(status().isCreated()).andReturn());
    String token = "Bearer " + registration.path("token").asText();
    String uid = registration.path("userId").asText();
    fixtures.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)", store.id(), uid, "linear");
    String toggle = "/api/admin/features/leaderboard";
    String board = "/api/game/leaderboard";
    mvc.perform(put(toggle).session(admin).with(csrf()).contentType("application/json").content("{\"enabled\":false}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.leaderboardEnabled").value(false)).andExpect(jsonPath("$.completed.linear").value(true));
    mvc.perform(get(board).header("Authorization", token)).andExpect(status().isNotFound());
    mvc.perform(put(toggle).session(admin).with(csrf()).contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest());
    assertFalse(fixtures.scalar("SELECT enabled FROM feature_toggles WHERE id='leaderboard'", Boolean.class));

    mvc.perform(put(toggle).session(admin).with(csrf()).contentType("application/json").content("{\"enabled\":true}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.leaderboardEnabled").value(true));
    mvc.perform(get(board).param("period", "all-time").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.player.score").value(100));
  }

  @Test
  void adminConfigurationPersistsAndValidatesThresholds() throws Exception {
    var admin = login("admin");
    mvc.perform(
            put("/api/admin/settings")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"platformName\":\"My Portal\",\"maintenance\":true}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/admin/settings").session(admin))
        .andExpect(jsonPath("$.platformName").value("My Portal"));
    mvc.perform(put("/api/admin/settings").session(admin).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("platformName", "My Portal", "maintenance", true,
            "topicNames", Map.of("queue", "Queue Lab", "linked", "Linked Lab")))))
        .andExpect(status().isOk());
    mvc.perform(get("/api/game/settings")).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.platformName").value("My Portal")).andExpect(jsonPath("$.maintenance").value(true))
        .andExpect(jsonPath("$.topicNames.queue").value("Queue Lab"))
        .andExpect(jsonPath("$.topicNames.linked").value("Linked Lab"));
    mvc.perform(
            put("/api/admin/algorithms/bubble")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Bubble\",\"difficulty\":\"Easy\",\"status\":\"Published\",\"config\":{\"timeLimit\":300,\"starThresholds\":[300,200,100],\"hintsAllowed\":true,\"prerequisites\":[]}}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/api/admin/algorithms/bubble")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Bubble\",\"difficulty\":\"Easy\",\"status\":\"Published\",\"config\":{\"timeLimit\":300,\"starThresholds\":[100,200,300],\"hintsAllowed\":true,\"prerequisites\":[\"selection\"]}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Cấu hình tạo vòng lặp bài tiên quyết."));
    mvc.perform(
            put("/api/admin/features/practice")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"enabled\":true}"))
        .andExpect(status().isOk());
    assertEquals(
        true,
        fixtures
            .scalar(
                "SELECT enabled FROM feature_toggles WHERE id='practice'", Boolean.class));
  }
}
