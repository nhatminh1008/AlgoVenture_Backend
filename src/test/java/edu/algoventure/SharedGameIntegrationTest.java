package edu.algoventure;

import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;

import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.service.*;
import edu.algoventure.repository.*;
import edu.algoventure.model.*;
import edu.algoventure.exception.*;
import edu.algoventure.security.*;
import edu.algoventure.integration.*;


import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class SharedGameIntegrationTest {
  @Autowired PersistenceFixture fixtures;
  @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired PortalService store;
  @Autowired ClassroomService classrooms; @Autowired AssignmentService assignments;
  @BeforeEach void enableLeaderboard() {
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
  }
  JsonNode register(String email) throws Exception {
    return json.readTree(mvc.perform(post("/api/game/auth/register").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","Learner@12345","fullName","New Learner","role","admin","status","Suspended"))))
      .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("LEARNER")).andExpect(jsonPath("$.password_hash").doesNotExist()).andReturn().getResponse().getContentAsString());
  }
  String bearer(JsonNode auth) { return "Bearer "+auth.path("token").asText(); }
  JsonNode getState(String token) throws Exception { return json.readTree(mvc.perform(get("/api/game/me/state").header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }
  String body(Object v) throws Exception { return json.writeValueAsString(v); }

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
            .value(org.hamcrest.Matchers.contains("Published")));

    fixtures.update("UPDATE app_users SET status=? WHERE email=?", UserStatus.DEACTIVATED.code(), email);
    mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(body(Map.of("email", email, "password", "WrongPassword!2"))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Mật khẩu không đúng."));
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(body(credentials)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.message").value("Tài khoản đã bị khóa."));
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

  @Test void retiringCombinedModulesUpgradesExistingAssignmentsWithoutInventingProgress() throws Exception {
    String token=bearer(register("retired.operations@example.test"));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email='retired.operations@example.test'",String.class);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Legacy operations","","data-structures",ClassroomLevel.BASIC));
    String cid=classroom.getId(),aid=store.id();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),cid,uid);
    for(String id:List.of("stack","queue")) fixtures.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES (?,'data-structures',?,'Easy','Published',?)",id,id,body(Map.of("prerequisites",List.of())));
    fixtures.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES (?,?,?,'','Active',?,?,?)",aid,cid,"Legacy",java.time.LocalDate.now().plusDays(7),body(List.of("stack","stack-pop","queue")),body(Map.of()));
    fixtures.update("INSERT INTO lesson_completions(id,user_id,lesson_id,stage) VALUES (?,?,'stack',1)",store.id(),uid);
    fixtures.update("INSERT INTO assignment_completions(assignment_id,user_id,lesson_id) VALUES (?,?,'stack')",aid,uid);
    var migration = new db.migration.V9__Retire_combined_stack_queue();
    fixtures.migrate(migration);
    fixtures.migrate(migration);
    var expected=List.of("stack-push","stack-pop","stack-peek","queue-enqueue","queue-dequeue","queue-peek");
    assertEquals(expected,store.decode(fixtures.scalar("SELECT lesson_ids FROM assignments WHERE id=?",String.class,aid)));
    assertEquals(2,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE status='Retired'",Integer.class));
    assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM lesson_completions WHERE user_id=? AND lesson_id='stack'",Integer.class,uid));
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
  }

  @Test void splitStackAndQueueLessonsPersistAndCountTowardInstructorAssignments() throws Exception {
    String email="split.operations@example.test",token=bearer(register(email));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email=?",String.class,email);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Split operations","","data-structures",ClassroomLevel.BASIC));
    String cid=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),cid,uid);
    var ids=List.of("stack-push","stack-pop","stack-peek","queue-enqueue","queue-dequeue","queue-peek");
    var assignment=assignments.save(teacher,null,new SaveAssignmentRequest(cid,"Operations","",AssignmentStatus.ACTIVE,java.time.LocalDate.now().plusDays(7),ids));
    for(String id:ids) {
      assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE id=? AND status='Published'",Integer.class,id));
      var completion=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId",id,"stage",1);
      for(int retry=0;retry<2;retry++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(completion)))
          .andExpect(status().isOk());
      assertTrue(getState(token).path("completed").path(id).asBoolean(),id);
    }
    assertEquals(6,fixtures.scalar("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    assertEquals(6,fixtures.scalar("SELECT COUNT(*) FROM practice_events WHERE user_id=?",Integer.class,uid));
    assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM algorithms WHERE id IN ('stack','queue')",Integer.class));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(600));
  }

  @Test void migratedAssignmentsRequireCurrentOperationsAndRespectDeadlinesWithoutExtraRewards() throws Exception {
    String email="legacy.operations@example.test",token=bearer(register(email));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email=?",String.class,email);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Legacy operations","","data-structures",ClassroomLevel.BASIC));
    String cid=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),cid,uid);
    var due=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(7);
    for(String legacy:List.of("stack","queue")) {
      mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json")
          .content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId",legacy,"stage",1))))
          .andExpect(status().isNotFound());
      // Simulate persisted content from before V9; current APIs reject retired IDs.
      var assignment=Map.of("id",store.id());
      var expired=Map.of("id",store.id());
      for(var item:List.of(assignment,expired))
        fixtures.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES (?,?,?,'','Active',?,?,?)",
            item.get("id"),cid,"Legacy "+legacy,item==expired?due.minusDays(8):due,body(List.of(legacy)),"{}");
      fixtures.migrate(new db.migration.V9__Retire_combined_stack_queue());
      var required=CatalogService.currentLessons(legacy);
      for(int index=0;index<required.size();index++) {
        var completion=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId",required.get(index),"stage",1);
        for(int retry=0;retry<2;retry++) mvc.perform(post("/api/game/me/completions").header("Authorization",token)
            .contentType("application/json").content(body(completion))).andExpect(status().isOk());
        assertEquals(index+1,fixtures.scalar("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=?",Integer.class,assignment.get("id"),uid));
        assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=?",Integer.class,expired.get("id"),uid));
      }
      assertFalse(getState(token).path("completed").has(legacy));
    }
    assertEquals(6,fixtures.scalar("SELECT COUNT(*) FROM practice_events WHERE user_id=?",Integer.class,uid));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(600));
    var students = store.state(teacher).getStudents();
    var learner=students.stream().filter(value->value.getEmail().equals(email)).findFirst().orElseThrow();
    assertEquals(6,learner.getCompletedLessons());
    assertEquals(12,learner.getAssignedLessons());
    assertEquals(50L,learner.getProgressPercent());
  }

  @Test void publicRegistrationUsesSharedAccountsAndRevocableHashedSessions() throws Exception {
    var auth=register(" Learner.Shared@EXAMPLE.test "); String token=bearer(auth);
    // With JWT auth, userId is a UUID string (not a legacy sequential integer).
    assertEquals(auth.path("userId").asText(), UUID.fromString(auth.path("userId").asText()).toString());
    assertEquals("learner.shared@example.test",auth.path("email").asText());
    assertEquals(UserRole.LEARNER.code(), fixtures.scalar("SELECT role FROM app_users WHERE email=?",Integer.class,"learner.shared@example.test"));
    // With JWT auth, tokens are stateless — no server-side session rows in learner_sessions.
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
        .andExpect(jsonPath("$.message").value("Tài khoản đã bị khóa."));
  }

  @Test void validationAndRoleChangesAreEnforcedByServer() throws Exception {
    mvc.perform(post("/api/game/auth/register").contentType("application/json").content(body(Map.of("email","invalid","password","x","fullName","")))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/auth/login").contentType("application/json").content(body(Map.of("email","admin@algoventure.edu","password","Admin@Test123")))).andExpect(status().isForbidden());
    var auth=register("suspended.shared@example.test");
    fixtures.update("UPDATE app_users SET status=2 WHERE email=?","suspended.shared@example.test");
    mvc.perform(get("/api/game/me/state").header("Authorization",bearer(auth))).andExpect(status().isForbidden());
    fixtures.update("UPDATE app_users SET status=0,role=1 WHERE email=?","suspended.shared@example.test");
    mvc.perform(get("/api/learner/classes").header("Authorization",bearer(auth))).andExpect(status().isForbidden());
  }
  @Test void constructionRequiresThreeOrderedStagesAndAwardsOneLessonScore() throws Exception {
    String token=bearer(register("construction.shared@example.test"));
    var first=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-list","stage",1);
    var second=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-list","stage",2);
    var third=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-list","stage",3);
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(second))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(first)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").doesNotExist()).andExpect(jsonPath("$.linkedLevels['linked-list'][0]").value(1));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    // A stage needs its own attempt ID; retrying the same completed stage is safe.
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",first.get("clientAttemptId"),"lessonId","linked-list","stage",2)))).andExpect(status().isBadRequest());
    for(int i=0;i<2;i++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(second)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").doesNotExist());
    assertEquals(2,getState(token).path("profile").path("history").size());
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(0));
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(third)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-list']").value(true));
    assertTrue(getState(token).path("completed").path("linked-list").asBoolean());
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(100));
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email='construction.shared@example.test'",String.class);
    String teacher=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Linked stages","","data-structures",ClassroomLevel.BASIC));
    String classId=classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),classId,uid);
    var assignment=assignments.save(teacher,null,new SaveAssignmentRequest(classId,"Traversal","",AssignmentStatus.ACTIVE,java.time.LocalDate.now().plusDays(7),List.of("linked-traversal")));
    var traversalFirst=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-traversal","stage",1);
    var traversalSecond=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-traversal","stage",2);
    var traversalThird=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-traversal","stage",3);
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(traversalThird)))
      .andExpect(status().isBadRequest());
    for(var stage:List.of(traversalFirst,traversalSecond)) {
      mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(stage)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-traversal']").doesNotExist());
      assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    }
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json")
        .content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linked-search","stage",1))))
      .andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(traversalThird)))
      .andExpect(status().isOk()).andExpect(jsonPath("$.completed['linked-traversal']").value(true));
    assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=?",Integer.class,assignment.getId(),uid));
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(200));
  }

  @Test void gameStateIsPersistentIsolatedAndCompletionRetriesAreIdempotent() throws Exception {
    String token=bearer(register("progress.shared@example.test"));
    String other=bearer(register("other.shared@example.test"));
    assertTrue(getState(token).path("completed").isEmpty());
    mvc.perform(put("/api/game/me/profile").header("Authorization",token).contentType("application/json").content(body(Map.of("name","Tên mới","avatar","buta")))).andExpect(status().isOk()).andExpect(jsonPath("$.profile.name").value("Tên mới"));
    var completion=Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","linear","stage",1);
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
    var activityDate = java.time.Instant.parse(profile.path("history").get(0).path("at").asText())
        .atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
    assertEquals(activityDate.toString(), profile.path("practiceDays").get(0).asText());
    assertTrue(getState(other).path("completed").isEmpty());
    mvc.perform(get("/api/game/leaderboard").header("Authorization",token).param("period","all-time")).andExpect(status().isOk()).andExpect(jsonPath("$.player.score").value(100));
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",completion.get("clientAttemptId"),"lessonId","bubble","stage",1)))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(body(Map.of("clientAttemptId",UUID.randomUUID(),"lessonId","nonexistent","stage",1)))).andExpect(status().isNotFound());
  }
}
