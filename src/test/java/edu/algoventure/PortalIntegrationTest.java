package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import edu.algoventure.enums.UserStatus;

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
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.hamcrest.Matchers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PortalIntegrationTest {
  @Test void healthTracksApplicationReadiness(@Autowired ApplicationContext context) throws Exception {
    try {
      AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
      mvc.perform(get("/api/health")).andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.status").value("OUT_OF_SERVICE"));
    } finally {
      AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
    }
    mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
  }

  @Autowired PersistenceFixture fixtures;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AccountService users;
  @Autowired PortalService store;
  @Autowired ClassroomService classrooms;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transaction;

  @Test
  @DirtiesContext(
      methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  void swaggerDocumentsApiAndSupportsCookieCsrfLogin() throws Exception {
    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    mvc.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.paths['/api/admin/users'].get").exists())
        .andExpect(jsonPath("$.paths['/api/auth/logout'].post").exists())
        .andExpect(jsonPath("$.paths['/api/auth/csrf'].get.parameters").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.LoginRequest.properties.email").exists())
        .andExpect(jsonPath("$.components.schemas.CreateUserRequest.required")
            .value(Matchers.not(Matchers.hasItem("status"))))
        .andExpect(jsonPath("$.components.schemas.GameStateResponse.properties.lessonProgress").exists())
        .andExpect(jsonPath("$.components.schemas.GameTokenResponse.properties.userId.type").value("string"))
        .andExpect(jsonPath("$.paths['/api/game/me/learning-attempts/{attemptId}'].put.requestBody.content['application/json'].schema.oneOf.length()").value(2))
        .andExpect(jsonPath("$.components.securitySchemes.session.name").value("JSESSIONID"));
    mvc.perform(get("/swagger-ui/swagger-initializer.js"))
        .andExpect(status().isOk())
        .andExpect(content().string(Matchers.containsString("X-XSRF-TOKEN")));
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

  JsonNode body(MvcResult result) throws Exception {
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
        java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(3).toString(),
        "lessonIds",
        lessons);
  }

  @Test
  void createsClassWithoutTopicColumnsAndLearnerCanJoinAndReadMixedChallengeSet() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    var classroom = body(mvc.perform(post("/api/instructor/classes").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(Map.of(
                "name", "General classroom", "description", "", "level", "basic"))))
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
        .content(json.writeValueAsString(Map.of("code", issueJoinCode(mvc, json, instructor, classroom.path("id").asText())))))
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
        .andExpect(jsonPath("$[*].id").value(Matchers.contains("array", "linked", "stack", "queue", "tree", "graph")))
        .andExpect(jsonPath("$[*].label").value(Matchers.contains("Array", "Linked List", "Stack", "Queue", "Tree", "Graph")))
        .andReturn());
    Map<String, List<String>> byTopic = new LinkedHashMap<>();
    topics.forEach(topic -> {
      List<String> ids = new ArrayList<>();
      topic.path("lessons").forEach(lesson -> ids.add(lesson.get(0).asText()));
      byTopic.put(topic.path("id").asText(), ids);
    });
    assertEquals(List.of("bubble", "selection", "insertion", "merge", "quick", "linear", "binary",
        "matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs"), byTopic.get("array"));
    assertEquals(List.of("stack-push", "stack-pop", "stack-peek", "stack-mixed"), byTopic.get("stack"));
    assertEquals(List.of("queue-enqueue", "queue-dequeue", "queue-peek", "queue-mixed"), byTopic.get("queue"));
    assertEquals(36, byTopic.values().stream().mapToInt(List::size).sum());
    assertEquals(36, byTopic.values().stream().flatMap(List::stream).distinct().count());
    byTopic.forEach((topicId, ids) -> assertEquals(new HashSet<>(ids), new HashSet<>(jdbc.queryForList(
        "SELECT id FROM algorithms WHERE topic_id=? AND status <> 'Retired'", String.class, topicId))));
    mvc.perform(get("/api/admin/curriculum").session(instructor)).andExpect(status().isForbidden());
    assertEquals(topics, body(mvc.perform(get("/api/instructor/curriculum").session(instructor))
        .andExpect(status().isOk()).andReturn()));
  }

  @Test
  void adminClassPagesIncludeOnlyTheInstructorNameAndRespectPageBoundaries() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    classroom(instructor, "Admin pagination A");
    classroom(instructor, "Admin pagination B");
    var expected = jdbc.queryForList("""
        select c.id, u.name as instructor from classrooms c left join app_users u on u.id=c.instructor_id
        order by c.created_at desc, c.id
        """);
    for (int page = 0; page < 2; page++) {
      mvc.perform(get("/api/admin/classes").session(admin).param("page", "" + page).param("size", "1"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(expected.size()))
          .andExpect(jsonPath("$.page").value(page))
          .andExpect(jsonPath("$.pages").value(expected.size()))
          .andExpect(jsonPath("$.items.length()").value(1))
          .andExpect(jsonPath("$.items[0].id").value(expected.get(page).get("id")))
          .andExpect(jsonPath("$.items[0].instructorName").value(expected.get(page).get("instructor")))
          .andExpect(jsonPath("$.items[0].email").doesNotExist());
    }
    mvc.perform(get("/api/admin/classes?page=0&size=51").session(admin)).andExpect(status().isBadRequest());
    mvc.perform(get("/api/admin/classes?page=-1").session(admin)).andExpect(status().isBadRequest());
    mvc.perform(get("/api/admin/classes?page=0").session(instructor)).andExpect(status().isForbidden());
  }

  @Test
  void adminCanViewClassesAndMembersButCannotManageMembership() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String classId = classroom(instructor, "Admin API check");
    String path = "/api/admin/classes/" + classId;
    String email = "membership.learner@example.test";
    String learnerId = createActiveUser(admin, email, "learner");
    String learner = gameLoginToken(json.writeValueAsString(Map.of("email", email, "password", "ApiTest@12345")));
    String inviteCode = issueJoinCode(mvc, json, instructor, classId);
    mvc.perform(post("/api/learner/classes/join").header("Authorization", learner).contentType("application/json")
            .content(json.writeValueAsString(Map.of("code", inviteCode))))
        .andExpect(status().isCreated());

    mvc.perform(get("/api/admin/classes").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '%s')].instructorId", classId)
            .value(Matchers.contains(users.byEmail("instructor@algoventure.edu").id())));
    mvc.perform(put(path + "/instructor").session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("instructorId", learnerId))))
        .andExpect(status().isNotFound());
    mvc.perform(post(path + "/members").session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("userId", learnerId))))
        .andExpect(status().isMethodNotAllowed());
    mvc.perform(delete(path + "/members/" + learnerId).session(admin).with(csrf()))
        .andExpect(status().isNotFound());
    mvc.perform(get(path + "/members").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(learnerId));
  }

  @Test
  void adminCanReadOnlyChallengeSetsBelongingToTheSelectedClass() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String classId = classroom(instructor, "Challenge set overview");
    String otherClassId = classroom(instructor, "Other challenge sets");
    String path = "/api/admin/classes/" + classId + "/challenge-sets";
    for (String id : List.of(classId, otherClassId)) {
      var form = new LinkedHashMap<>(assignment(id, "Active", List.of("bubble", "stack-push")));
      form.put("title", id.equals(classId) ? "Practice for this class" : "Other class practice");
      mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
              .contentType("application/json").content(json.writeValueAsString(form)))
          .andExpect(status().isCreated());
    }
    var draft = new LinkedHashMap<>(assignment(classId, "Draft", List.of("queue-enqueue")));
    draft.put("title", "Draft for this class");
    mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(draft)))
        .andExpect(status().isCreated());
    mvc.perform(put("/api/admin/classes/" + classId + "/lock").session(admin).with(csrf())
            .contentType("application/json").content("{\"locked\":true}"))
        .andExpect(status().isOk());

    mvc.perform(get(path).session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].title").value("Draft for this class"))
        .andExpect(jsonPath("$[0].status").value("Draft"))
        .andExpect(jsonPath("$[1].title").value("Practice for this class"))
        .andExpect(jsonPath("$[1].classId").value(classId))
        .andExpect(jsonPath("$[1].status").value("Active"))
        .andExpect(jsonPath("$[1].lessonIds[1]").value("stack-push"));
    mvc.perform(get(path).session(instructor)).andExpect(status().isForbidden());
    mvc.perform(post(path).session(admin).with(csrf())).andExpect(status().isMethodNotAllowed());
    mvc.perform(get("/api/admin/classes/unknown-class/challenge-sets").session(admin)).andExpect(status().isNotFound());
  }

  @Test
  void adminSeesBlockingClassesAndOnlyOpenAssignmentsWhenHidingALesson() throws Exception {
    var admin = login("admin");
    var instructor = login("instructor");
    String id = classroom(instructor, "Role and publication check");
    String instructorId = users.byEmail("instructor@algoventure.edu").id();
    mvc.perform(get("/api/admin/users/{id}/role-dependencies", instructorId).session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].id").value(Matchers.hasItem(id)));
    for (String statusName : List.of("Active", "Draft")) {
      var form = new LinkedHashMap<>(assignment(id, statusName, List.of("bubble")));
      form.put("due", java.time.LocalDate.now().plusDays(3).toString());
      form.put("title", statusName + " assignment");
      mvc.perform(post("/api/instructor/assignments").session(instructor).with(csrf())
              .contentType("application/json").content(json.writeValueAsString(form)))
          .andExpect(status().isCreated());
    }
    mvc.perform(get("/api/admin/algorithms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'bubble')].openAssignmentCount").value(Matchers.contains(1)));
  }

  @Test
  void featureAuditIdentifiesTheSwitchAndIgnoresRepeatedWrites() throws Exception {
    var admin = login("admin");
    jdbc.update("update feature_toggles set enabled=true where id = 'practice'");
    for (int i = 0; i < 2; i++) {
      mvc.perform(put("/api/admin/features/practice").session(admin).with(csrf())
              .contentType("application/json").content("{\"enabled\":false}"))
          .andExpect(status().isOk());
    }
    mvc.perform(get("/api/admin/features").session(admin))
        .andExpect(jsonPath("$[?(@.id == 'adaptive')]").isEmpty())
        .andExpect(jsonPath("$[?(@.id == 'practice')].enabled").value(Matchers.contains(false)));
    mvc.perform(put("/api/admin/features/adaptive").session(admin).with(csrf())
            .contentType("application/json").content("{\"enabled\":true}"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/game/features"))
        .andExpect(jsonPath("$[?(@.id == 'adaptive')]").isEmpty());
    mvc.perform(get("/api/admin/audit-logs").session(admin).param("kind", "feature.configure")
            .param("q", "id=practice"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.events.length()").value(1))
        .andExpect(jsonPath("$.events[0].changedFields").value(Matchers.contains("id=practice", "enabled=true>false")));
    mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(jsonPath("$.eventKinds").value(Matchers.hasItem("feature.configure")));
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
                {"difficulty":"Easy","status":"Published",
                 "config":{"timeLimit":300,"starThresholds":[100,200,300],"hintsAllowed":true,"prerequisites":[]}}
                """))
        .andExpect(status().isOk());
    mvc.perform(get("/api/admin/algorithms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'bubble')].name")
            .value(Matchers.contains("Bubble Sort")));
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

  @ParameterizedTest
  @CsvSource({"instructor, false", "instructor, true", "learner, false", "learner, true"})
  void createsInstructorAndLearnerAsActiveRegardlessOfRequestedStatus(String role, boolean sendsSuspended) throws Exception {
    var admin = login("admin");
    var request = new LinkedHashMap<>(Map.of(
        "email", "create-" + role + "-" + sendsSuspended + "@example.test",
        "name", "New account", "role", role, "password", "ApiTest@12345"));
    if (sendsSuspended) request.put("status", "Suspended");

    var created = body(mvc.perform(post("/api/admin/users").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.role").value(role))
        .andExpect(jsonPath("$.status").value("Active"))
        .andReturn());

    Integer persistedStatus = fixtures.scalar("SELECT status FROM app_users WHERE id = ?", Integer.class,
        created.path("id").asText());
    assertEquals(UserStatus.ACTIVE.code(), persistedStatus);
  }

  @ParameterizedTest
  @ValueSource(strings = {"instructor", "learner"})
  void creatingAnotherAccountPreservesExistingSuspendedAccount(String role) throws Exception {
    var admin = login("admin");
    String previousId = createActiveUser(admin, "existing-suspended-" + role + "@example.test", role);
    mvc.perform(put("/api/admin/users/{id}/lock", previousId).session(admin).with(csrf()))
        .andExpect(status().isNoContent());
    long authVersion = users.byId(previousId).getAuthVersion();
    var request = Map.of("email", "new-active-" + role + "@example.test", "name", "New account",
        "role", role, "password", "ApiTest@12345");

    mvc.perform(post("/api/admin/users").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Active"));

    assertEquals("Suspended", users.byId(previousId).status());
    assertEquals(authVersion, users.byId(previousId).getAuthVersion());
  }

  @Test
  void creatingAdminStillRequiresAndHonorsTheSelectedStatus() throws Exception {
    var admin = login("admin");
    var request = new LinkedHashMap<>(Map.of("email", "new-admin-status@example.test",
        "name", "New Admin", "role", "admin", "password", "ApiTest@12345"));

    mvc.perform(post("/api/admin/users").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.status").isString());

    request.put("status", "Suspended");
    mvc.perform(post("/api/admin/users").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Suspended"));
  }

  @Test
  void adminCanChangeRoleBetweenLearnerAndInstructorAndInvalidateOldTokens() throws Exception {
    var admin = login("admin");
    String email = "role-change@example.test";
    String id = createActiveUser(admin, email, "learner");
    String credentials = json.writeValueAsString(Map.of("email", email, "password", "ApiTest@12345"));
    String learnerToken = gameLoginToken(credentials);

    changeRole(admin, id, "instructor").andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("instructor"));
    mvc.perform(get("/api/game/me/state").header("Authorization", learnerToken))
        .andExpect(status().isUnauthorized());
    String instructorToken = gameLoginToken(credentials);
    mvc.perform(get("/api/learner/classes").header("Authorization", instructorToken))
        .andExpect(status().isForbidden());

    changeRole(admin, id, "learner").andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("learner"));
    mvc.perform(get("/api/game/me/state").header("Authorization", instructorToken))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/learner/classes").header("Authorization", gameLoginToken(credentials)))
        .andExpect(status().isOk());
    assertEquals("learner", users.byId(id).role());
    assertEquals(2, roleAuditCount(id));
    assertRoleAudit(admin, id, "learner", "instructor", "SUCCESS");
    assertRoleAudit(admin, id, "instructor", "learner", "SUCCESS");
  }

  @Test
  void adminCannotChangeOwnRole() throws Exception {
    var admin = login("admin");
    String id = users.byEmail("admin@algoventure.edu").id();

    changeRole(admin, id, "instructor").andExpect(status().isBadRequest());

    assertEquals("admin", users.byId(id).role());
    assertEquals(1, roleAuditCount(id));
    assertRoleAudit(admin, id, "admin", "instructor", "REJECTED");
  }

  @Test
  void adminCannotChangeRoleOfAnotherAdmin() throws Exception {
    var admin = login("admin");
    String id = createActiveUser(admin, "other-admin-role@example.test", "admin");

    changeRole(admin, id, "learner").andExpect(status().isBadRequest());

    assertEquals("admin", users.byId(id).role());
    assertEquals(1, roleAuditCount(id));
    assertRoleAudit(admin, id, "admin", "learner", "REJECTED");
  }

  @ParameterizedTest
  @ValueSource(strings = {"learner", "instructor"})
  void adminCannotPromoteAnotherAccountToAdmin(String currentRole) throws Exception {
    var admin = login("admin");
    String id = createActiveUser(admin, "role-promotion-" + currentRole + "@example.test", currentRole);
    long authVersion = users.byId(id).getAuthVersion();

    changeRole(admin, id, "admin").andExpect(status().isBadRequest());

    var account = users.byId(id);
    assertEquals(currentRole, account.role());
    assertEquals(authVersion, account.getAuthVersion());
    assertEquals(1, roleAuditCount(id));
    assertRoleAudit(admin, id, currentRole, "admin", "REJECTED");
  }

  @Test
  void adminCannotSetAnUnknownRole() throws Exception {
    var admin = login("admin");
    String id = createActiveUser(admin, "unknown-role@example.test", "learner");

    changeRole(admin, id, "unknown").andExpect(status().isBadRequest());

    assertEquals("learner", users.byId(id).role());
    assertEquals(0, roleAuditCount(id));
  }

  @Test
  void nonAdminsCannotChangeRoles() throws Exception {
    var admin = login("admin");
    String email = "role-unauthorized@example.test";
    String id = createActiveUser(admin, email, "learner");
    var learner = learnerPortalSession(json.writeValueAsString(Map.of("email", email, "password", "ApiTest@12345")));
    var instructor = login("instructor");

    changeRole(learner, id, "instructor").andExpect(status().isForbidden());
    changeRole(instructor, id, "instructor").andExpect(status().isForbidden());

    assertEquals("learner", users.byId(id).role());
    assertEquals(0, roleAuditCount(id));
  }

  @Test
  void auditResponsePreservesLegacyRoleChangeFields() throws Exception {
    var admin = login("admin");
    String actorId = users.byEmail("admin@algoventure.edu").id();
    String targetId = createActiveUser(admin, "legacy-role-log@example.test", "learner");
    String logId = UUID.randomUUID().toString();
    fixtures.update("""
        INSERT INTO audit_events(id, actor_id, action, target_account_id, changed_fields, created_at)
        VALUES (?, ?, 'user.role_change', ?, 'role', CURRENT_TIMESTAMP)
        """, logId, actorId, targetId);

    var logs = body(mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(status().isOk()).andReturn()).path("logs");
    var legacy = StreamSupport.stream(logs.spliterator(), false)
        .filter(event -> logId.equals(event.path("id").asText())).findFirst().orElseThrow();

    assertEquals(actorId, legacy.path("actorId").asText());
    assertEquals(targetId, legacy.path("targetAccountId").asText());
    assertEquals(json.valueToTree(List.of("role")), legacy.path("changedFields"));
    assertFalse(legacy.has("previousRole"));
    assertFalse(legacy.has("requestedRole"));
    assertFalse(legacy.has("source"));
    assertFalse(legacy.has("outcome"));
  }

  private void assertRoleAudit(MockHttpSession admin, String target, String previous, String requested, String outcome)
      throws Exception {
    var logs = body(mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(status().isOk()).andReturn()).path("logs");
    var event = StreamSupport.stream(logs.spliterator(), false)
        .filter(row -> "user.role_change".equals(row.path("action").asText())
            && target.equals(row.path("targetAccountId").asText())
            && requested.equals(row.path("requestedRole").asText()))
        .findFirst().orElseThrow();

    assertEquals(users.byEmail("admin@algoventure.edu").id(), event.path("actorId").asText());
    assertEquals(previous, event.path("previousRole").asText());
    assertEquals("PORTAL_API", event.path("source").asText());
    assertEquals(outcome, event.path("outcome").asText());
    assertDoesNotThrow(() -> Instant.parse(event.path("createdAt").asText()));
    assertEquals(json.valueToTree("SUCCESS".equals(outcome) ? List.of("role") : List.of()),
        event.path("changedFields"));
  }

  private ResultActions changeRole(MockHttpSession session, String id, String role)
      throws Exception {
    return mvc.perform(put("/api/admin/users/{id}/role", id).session(session).with(csrf())
        .contentType("application/json").content(json.writeValueAsString(Map.of("role", role))));
  }

  private int roleAuditCount(String id) {
    return fixtures.scalar("SELECT count(*) FROM audit_events WHERE action = 'user.role_change' AND target_account_id = ?",
        Integer.class, id);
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
    payload.put("lessonConfigs",Map.of("bubble",Map.of("input",List.of(3,2),"timeLimitSeconds",90,"difficulty","easy","sortOrder","ascending")));
    payload.put("status","Active");
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isOk());
    mvc.perform(put("/api/instructor/assignments/"+id).session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(payload))).andExpect(status().isBadRequest());
  }

  @Test
  void assignmentTemplateApiReportsTheExactSortedInputField() throws Exception {
    var session = login("instructor");
    var payload = Map.of("title", "Already sorted", "description", "", "algorithmIds", List.of("bubble"),
        "algorithmConfigs", Map.of("bubble", Map.of("input", List.of(1, 2, 2), "sortOrder", "ascending")));
    mvc.perform(post("/api/instructor/assignment-templates").session(session).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(payload)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors['algorithmConfigs.bubble.input']").isNotEmpty());
  }

  @Test
  void savesTimeAndDifficultyForSelectedLessonsAcrossAllTopics() throws Exception {
    var instructor = login("instructor");
    String classId = classroom(instructor, "Configure all topics");
    var lessons = List.of("linear", "matrix-spiral", "linked-list", "stack-push", "stack-mixed",
        "queue-enqueue", "queue-mixed", "tree-basics", "graph-basics");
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
      String lesson = lessons.get(i);
      assertEquals(Set.of("stack-push", "queue-enqueue").contains(lesson) ? "easy" : "medium",
          config.path("difficulty").asText());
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
  void archivedDraftsAndPublishedQuizzesPreserveTheAttachmentFreeClientContract() throws Exception {
    var instructor = login("instructor");
    String cid = classroom(instructor, "Quizzes");
    String learnerId = store.id();
    users.create(learnerId, "quiz-attachment@example.test", "Quiz recipient", "unused-fixture-password",
        edu.algoventure.enums.UserRole.LEARNER, UserStatus.ACTIVE);
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), cid, learnerId);
    mvc.perform(put("/api/instructor/classes/" + cid).session(instructor).with(csrf())
            .contentType("application/json")
            .content("""
                {"name":"Updated Quizzes","description":"Quizzes","topicId":"sorting","level":"basic"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Updated Quizzes"));
    String oldPath = "/api/instructor/classes/" + cid + "/materials";
    mvc.perform(get(oldPath).session(instructor)).andExpect(status().isNotFound());
    mvc.perform(post(oldPath).session(instructor).with(csrf())).andExpect(status().isNotFound());
    mvc.perform(get(oldPath + "/old/download").session(instructor)).andExpect(status().isNotFound());
    mvc.perform(delete(oldPath + "/old").session(instructor).with(csrf())).andExpect(status().isNotFound());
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
            "due", "2099-11-10",
            "questions",
            List.of(question),
            "materialIds",
            List.of(),
            "recipientUserIds",
            List.of(learnerId));
    var linked = new LinkedHashMap<String, Object>(quiz);
    linked.put("materialIds", List.of("legacy-material-id"));
    mvc.perform(post("/api/instructor/quizzes").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(linked)))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.materialIds").isString());
    var draft = new LinkedHashMap<>(quiz);
    draft.remove("materialIds");
    draft.remove("recipientUserIds");
    draft.put("status", "Draft");
    String draftId = body(mvc.perform(post("/api/instructor/quizzes").session(instructor).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(draft)))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.materialIds").isArray())
        .andExpect(jsonPath("$.materialIds").isEmpty()).andReturn()).path("id").asText();
    draft.put("title", "Updated draft");
    String draftPath = "/api/instructor/quizzes/" + draftId;
    mvc.perform(put(draftPath).session(instructor).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(draft)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("Updated draft"));
    mvc.perform(delete(draftPath).session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/instructor/state").session(instructor)).andExpect(status().isOk())
        .andExpect(jsonPath("$.quizzes[?(@.id == '%s')]", draftId).isEmpty());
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
    var state = body(mvc.perform(get("/api/instructor/state").session(instructor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quizzes[?(@.id == '%s')]", qid).isNotEmpty()).andReturn());
    state.get("quizzes").forEach(row -> assertEquals(json.createArrayNode(), row.get("materialIds")));
    mvc.perform(
            put("/api/instructor/quizzes/" + qid)
                .session(instructor)
                .with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(quiz)))
        .andExpect(status().isBadRequest());
    mvc.perform(delete("/api/instructor/quizzes/" + qid).session(instructor).with(csrf()))
        .andExpect(status().isConflict());
    mvc.perform(post("/api/instructor/assignments/" + qid + "/cancel").session(instructor).with(csrf())
        .contentType("application/json").content("{\"reason\":\"Sent by mistake\"}")).andExpect(status().isNoContent());
    mvc.perform(delete("/api/instructor/quizzes/" + qid).session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(delete("/api/instructor/assignments/" + qid).session(instructor).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/instructor/state").session(instructor)).andExpect(status().isOk())
        .andExpect(jsonPath("$.quizzes[?(@.id == '%s')].archivedAt", qid).isNotEmpty());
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
  void adminCanEditOwnProfileButCannotChangeOwnEmailRoleOrStatus() throws Exception {
    var admin = login("admin");
    String adminId = users.byEmail("admin@algoventure.edu").id();
    mvc.perform(put("/api/admin/users/{id}/lock", adminId).session(admin).with(csrf()))
        .andExpect(status().isBadRequest());

    mvc.perform(put("/api/admin/me/profile").session(admin).with(csrf())
        .contentType("application/json")
        .content("""
            {"name":"Updated Admin","dateOfBirth":"1990-05-12",
             "phone":"+84 912 345 678","address":"Updated address","role":"learner","status":"Suspended"}
            """)).andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("admin@algoventure.edu"))
        .andExpect(jsonPath("$.name").value("Updated Admin"))
        .andExpect(jsonPath("$.dateOfBirth").value("1990-05-12"))
        .andExpect(jsonPath("$.phone").value("+84 912 345 678"))
        .andExpect(jsonPath("$.address").value("Updated address"))
        .andExpect(jsonPath("$.role").value("admin"))
        .andExpect(jsonPath("$.status").value("Active"));

    for (var path : List.of("/api/admin/me/profile", "/api/profile")) {
      mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json")
              .content("""
                  {"email":"replacement.admin@example.test","name":"Unwanted update"}
                  """))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(get("/api/auth/me").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("admin@algoventure.edu"))
        .andExpect(jsonPath("$.name").value("Updated Admin"));
  }

  @Test
  void adminCanViewAndLockExistingAccountWithStatusOnlyAudit() throws Exception {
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
        .contentType("application/json").content("""
            {"name":"Unwanted update","role":"admin","status":"Suspended",
             "profile":{"phone":null,"address":"Updated address"}}
            """)).andExpect(status().isNotFound());
    mvc.perform(put("/api/admin/learners/{id}/profile", id).session(admin).with(csrf())
        .contentType("application/json").content("""
            {"email":"other@example.test","name":"Unwanted update"}
            """)).andExpect(status().isNotFound());
    mvc.perform(delete("/api/admin/users/{id}", id).session(admin).with(csrf()))
        .andExpect(status().isNotFound());
    for (int retry = 0; retry < 2; retry++) {
      mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
          .andExpect(status().isNoContent());
    }
    var locked = users.byId(id);
    assertEquals("Suspended", locked.status());
    assertEquals("learner", locked.role());
    assertEquals("Profile Audit", locked.name());
    assertEquals("audit.profile@example.test", locked.email());
    assertEquals("+84 912 345 678", locked.getPhone());
    assertEquals("Initial address", locked.getAddress());
    mvc.perform(get("/api/admin/export").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.users[0].password_hash").doesNotExist());

    var analytics = body(mvc.perform(get("/api/admin/analytics").session(admin))
        .andExpect(status().isOk()).andReturn());
    var changes = new ArrayList<JsonNode>();
    analytics.path("logs").forEach(log -> {
      if (id.equals(log.path("targetAccountId").asText())) changes.add(log);
    });
    assertEquals(2, changes.size());
    assertTrue(changes.stream().anyMatch(log -> log.path("action").asText().equals("user.create")));
    var lockLog = changes.stream().filter(log -> log.path("action").asText().equals("user.lock"))
        .findFirst().orElseThrow();
    assertEquals("[\"status\"]", lockLog.path("changedFields").toString());
    assertEquals(adminId, lockLog.path("actorId").asText());
    assertEquals("admin@algoventure.edu", lockLog.path("actorEmail").asText());
    assertEquals("audit.profile@example.test", lockLog.path("targetAccountEmail").asText());
    assertFalse(analytics.toString().contains("Initial address"));
    assertFalse(analytics.toString().contains("Profile@Test123"));
  }

  @Test
  void suspendedAccountLosesExistingSession() throws Exception {
    var instructor = login("instructor");
    var admin = login("admin");
    String id = users.byEmail("instructor@algoventure.edu").id();
    mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/instructor/state").session(instructor))
        .andExpect(status().isUnauthorized());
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

    if ("Suspended".equals(lockedStatus)) {
      mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
          .andExpect(status().isNoContent());
    } else {
      users.updateStatus(id, UserStatus.DEACTIVATED);
    }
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

    users.updateStatus(id, UserStatus.ACTIVE);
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
          mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
              .andExpect(status().isNoContent());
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
      users.updateStatus(id, UserStatus.ACTIVE);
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

  @Test
  void instructorCanUpdateOwnProfile() throws Exception {
    var instructor = login("instructor");
    mvc.perform(put("/api/instructor/me/profile").session(instructor).with(csrf())
            .contentType("application/json")
            .content("""
                {"email":"instructor@algoventure.edu","name":"Updated Instructor"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Updated Instructor"));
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
    String valid = "{\"maintenance\":true,\"maintenanceReason\":\"QA upgrade\"}";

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
    assertEquals("AlgoVenture", saved.path("platformName").asText());
    assertTrue(saved.path("maintenance").asBoolean());
    var invalid = json.writeValueAsString(Map.of("platformName", " ", "maintenance", false));
    mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json").content(invalid))
        .andExpect(status().isBadRequest());
    assertEquals(saved, body(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn()));
    var exported = body(mvc.perform(get("/api/admin/export").session(admin)).andExpect(status().isOk()).andReturn());
    assertEquals(saved, exported.path("settings"));
    assertEquals(json.getNodeFactory().numberNode(0), exported.at("/analytics/counts/materials"));
    mvc.perform(get("/api/admin/analytics").session(admin)).andExpect(status().isOk())
        .andExpect(jsonPath("$.counts.materials").value(0));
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
              "difficulty", "Easy", "status", publication, "config", Map.of(
                  "timeLimit", 300, "starThresholds", List.of(100, 200, 300),
                  "hintsAllowed", true, "prerequisites", List.of())))))
          .andExpect(status().isOk());
      var rules = body(mvc.perform(get("/api/game/lesson-rules")).andExpect(status().isOk())
          .andExpect(header().string("Cache-Control", "no-store")).andReturn());
      assertTrue(rules.isArray());
      var bubble = StreamSupport.stream(rules.spliterator(), false)
          .filter(rule -> "bubble".equals(rule.path("id").asText())).findFirst().orElseThrow();
      assertTrue(bubble.path("published").isBoolean());
      assertEquals("Publish".equals(publication), bubble.path("published").asBoolean());
      assertEquals("Bubble Sort", bubble.path("name").asText());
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
    fixtures.stageScore(uid, "linear", 1, 900, java.time.OffsetDateTime.now());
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
        .andExpect(jsonPath("$.player.score").value(900));
  }

  @Test
  void adminConfigurationPersistsAndValidatesThresholds() throws Exception {
    var admin = login("admin");
    mvc.perform(
            put("/api/admin/settings")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content("{\"maintenance\":true,\"maintenanceReason\":\"QA upgrade\"}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/admin/settings").session(admin))
        .andExpect(jsonPath("$.platformName").value("AlgoVenture"));
    mvc.perform(put("/api/admin/settings").session(admin).with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("topicNames", Map.of("queue", "Queue Lab", "linked", "Linked Lab")))))
        .andExpect(status().isOk());
    mvc.perform(get("/api/game/settings")).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.platformName").value("AlgoVenture")).andExpect(jsonPath("$.maintenance").value(true))
        .andExpect(jsonPath("$.topicNames.queue").value("Queue Lab"))
        .andExpect(jsonPath("$.topicNames.linked").value("Linked Lab"));
    mvc.perform(
            put("/api/admin/algorithms/bubble")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"difficulty\":\"Easy\",\"status\":\"Published\",\"config\":{\"timeLimit\":300,\"starThresholds\":[300,200,100],\"hintsAllowed\":true,\"prerequisites\":[]}}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            put("/api/admin/algorithms/bubble")
                .session(admin)
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"difficulty\":\"Easy\",\"status\":\"Published\",\"config\":{\"timeLimit\":300,\"starThresholds\":[100,200,300],\"hintsAllowed\":true,\"prerequisites\":[\"selection\"]}}"))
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
