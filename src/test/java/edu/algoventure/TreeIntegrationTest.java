package edu.algoventure;

import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.GameDifficulty;

import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.service.*;
import edu.algoventure.repository.*;
import edu.algoventure.model.*;
import edu.algoventure.exception.*;
import edu.algoventure.security.*;
import edu.algoventure.integration.*;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.domain.game.TreeWorkTrace;


import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import db.migration.V10__Split_tree_traversal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

@Import({PersistenceFixture.class, HistoricalSchemaFixture.class, ClassroomDeviceFixture.class})
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class TreeIntegrationTest {
  @Autowired PersistenceFixture fixtures;
  @Autowired HistoricalSchemaFixture historical;
  @Autowired JdbcTemplate jdbc;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired PortalService store;
  @Autowired ClassroomService classrooms;
  @Autowired AssignmentService assignments;
  @PersistenceContext EntityManager entityManager;

  String learner(String email) throws Exception {
    var result = mvc.perform(post("/api/game/auth/register").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", email, "password", "Learner@Test123", "fullName", "Tree Learner"))))
        .andExpect(status().isCreated()).andReturn();
    return "Bearer " + json.readTree(result.getResponse().getContentAsString()).path("token").asText();
  }
  String uid(String email) {
    return fixtures.scalar("SELECT id FROM app_users WHERE email=?", String.class, email);
  }
  String classroom(String uid) {
    String owner = uid("instructor@algoventure.edu");
    var classroom = classrooms.save(owner, null, new SaveClassroomRequest("Tree QA", "", ClassroomLevel.BASIC));
    String cid = classroom.getId();
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), cid, uid);
    return cid;
  }
  ResultActions complete(String token, String lesson) throws Exception {
    return complete(token, lesson, null);
  }

  private ResultActions complete(String token, String lesson, String assignmentId) throws Exception {
    if ("tree-dfs".equals(lesson) || "tree-bfs".equals(lesson)) return traversal(token, lesson, "web", -1, assignmentId);
    if (TreeWorkTrace.supports(lesson)) return treeWork(token, lesson, false, assignmentId);
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(Map.of("clientAttemptId", UUID.randomUUID(), "lessonId", lesson, "stage", 1))));
  }
  JsonNode state(String token) throws Exception {
    return json.readTree(mvc.perform(get("/api/game/me/state").header("Authorization", token))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }
  void migration() throws Exception {
    fixtures.migrate(new V10__Split_tree_traversal());
  }
  void oldAlgorithm(String id, String config) {
    fixtures.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES (?,'data-structures',?,'Medium','Published',?)", id, id, config);
  }
  void completion(String uid, String lesson) {
    fixtures.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)", store.id(), uid, lesson);
  }
  int assignedCount(String aid) {
    return fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=?", Integer.class, aid);
  }
  int score(String token) throws Exception {
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id='leaderboard'");
    return json.readTree(mvc.perform(get("/api/game/leaderboard").param("period", "all-time").header("Authorization", token))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("player").path("score").asInt();
  }

  private ResultActions treeWork(String token, String lesson, boolean corrupt, String assignmentId) throws Exception {
    var issue = post("/api/game/me/tree-work-challenges").header("Authorization", token).param("lessonId", lesson);
    if (assignmentId != null) issue.param("assignmentId", assignmentId);
    var response = mvc.perform(issue).andExpect(status().isCreated()).andReturn().getResponse();
    entityManager.flush();
    var challenge = json.readTree(response.getContentAsString());
    var actions = new ArrayList<Map<String, Object>>();
    for (int round = 0; round < challenge.path("rounds").size(); round++) {
      var plan = challenge.path("rounds").get(round);
      var nodes = new HashMap<Integer, Integer>();
      plan.path("nodes").fields().forEachRemaining(field -> nodes.put(Integer.parseInt(field.getKey()), field.getValue().asInt()));
      actions.add(Map.of("action", "round", "index", round));
      if ("tree-basics".equals(lesson)) {
        if (round == 1) {
          var examples = List.of(0, 3, 1, 4, 0, 1);
          for (int label = 0; label < examples.size(); label++)
            actions.add(Map.of("action", "label", "index", examples.get(label), "target", label));
        } else nodes.forEach((slot, value) -> actions.add(Map.of("action", "node", "index", slot, "target", value)));
        continue;
      }
      for (var task : plan.path("tasks")) {
        int slot = 0, value = task.asInt();
        while (nodes.containsKey(slot)) {
          actions.add(Map.of("action", "visit", "index", slot));
          int current = nodes.get(slot);
          if (current == value) break;
          slot = 2 * slot + (value < current ? 1 : 2);
        }
        if ("bst-insert".equals(lesson)) {
          actions.add(Map.of("action", "insert", "index", slot, "target", value));
          nodes.put(slot, value);
        } else if ("bst-delete".equals(lesson)) {
          actions.add(Map.of("action", "remove", "index", slot));
          int left = 2 * slot + 1, right = left + 1;
          if (nodes.containsKey(left) && nodes.containsKey(right)) {
            int successor = right;
            while (true) {
              actions.add(Map.of("action", "visit", "index", successor));
              int next = 2 * successor + 1;
              if (!nodes.containsKey(next)) break;
              successor = next;
            }
            actions.add(Map.of("action", "replace", "index", successor, "target", slot));
            int child = 2 * successor + 2;
            if (nodes.containsKey(child))
              actions.add(Map.of("action", "replace", "index", child, "target", successor));
          } else if (nodes.containsKey(left) || nodes.containsKey(right)) {
            actions.add(Map.of("action", "replace", "index", nodes.containsKey(left) ? left : right, "target", slot));
          }
        }
      }
    }
    String id = challenge.path("clientAttemptId").asText();
    if (corrupt)
      submitTreeProof(token, lesson, assignmentId, id, actions.subList(0, actions.size() - 1))
          .andExpect(status().isBadRequest());
    return submitTreeProof(token, lesson, assignmentId, id, actions);
  }

  private ResultActions traversal(String token, String lesson, String client, int wrongRound, String assignmentId) throws Exception {
    return traversalProof(token, lesson, wrongRound, assignmentId, issueTraversal(token, lesson, client, assignmentId));
  }

  private String issueTraversal(String token, String lesson, String client, String assignmentId) throws Exception {
    var issue = post("/api/game/me/tree-traversal-challenges").header("Authorization", token)
        .param("lessonId", lesson).param("client", client);
    if (assignmentId != null) issue.param("assignmentId", assignmentId);
    var response = mvc.perform(issue).andExpect(status().isCreated()).andReturn().getResponse();
    // Persist the issued timestamp before the next request shares this test transaction.
    entityManager.flush();
    return json.readTree(response.getContentAsString()).path("clientAttemptId").asText();
  }

  private ResultActions traversalProof(String token, String lesson, int wrongRound, String assignmentId, String id)
      throws Exception {
    var rounds = "tree-dfs".equals(lesson) ? List.of(List.of(0, 1, 3, 4, 2, 5, 6),
        List.of(3, 1, 4, 0, 5, 2, 6), List.of(3, 4, 1, 5, 6, 2, 0))
        : List.of(List.of(0, 1, 2), List.of(0, 1, 2, 3, 4), List.of(0, 1, 2, 3, 4, 5, 6));
    var actions = new ArrayList<Map<String, Object>>();
    for (int round = 0; round < rounds.size(); round++) {
      var order = new ArrayList<>(rounds.get(round));
      if (round == wrongRound) java.util.Collections.swap(order, 1, 2);
      for (int slot : order) actions.add(Map.of("action", "visit", "index", slot, "target", round));
    }
    return submitTreeProof(token, lesson, assignmentId, id, actions);
  }

  private ResultActions submitTreeProof(String token, String lesson, String assignmentId, String id,
      List<Map<String, Object>> actions) throws Exception {
    var completion = new java.util.HashMap<String, Object>(Map.of("clientAttemptId", id,
        "lessonId", lesson, "stage", 1, "actions", actions));
    if (assignmentId != null) completion.put("assignmentId", assignmentId);
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(completion)));
  }

  @Test void newLearnerCompletesTheCurrentTreeRouteAndInstructorReceivesResults() throws Exception {
    String token = learner("new.tree@example.test"), uid = uid("new.tree@example.test");
    String cid = classroom(uid);
    var ids = List.of("tree-basics", "tree-dfs", "tree-bfs", "bst-search", "bst-insert", "bst-delete");
    var assignment = assignments.save(uid("instructor@algoventure.edu"), null,
        new SaveAssignmentRequest(cid, "Trees", "", AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), ids));
    complete(token, "tree-dfs").andExpect(status().isBadRequest());
    complete(token, "bst-search").andExpect(status().isBadRequest());
    complete(token, "tree-basics", assignment.getId()).andExpect(status().isOk());
    complete(token, "tree-bfs").andExpect(status().isBadRequest());
    complete(token, "tree-dfs", assignment.getId()).andExpect(status().isOk());
    traversal(token, "tree-bfs", "web", 0, null).andExpect(status().isBadRequest());
    String traversalId = issueTraversal(token, "tree-bfs", "unity", assignment.getId());
    for (int round = 0; round < 3; round++)
      traversalProof(token, "tree-bfs", round, assignment.getId(), traversalId).andExpect(status().isBadRequest());
    traversalProof(token, "tree-bfs", -1, assignment.getId(), traversalId).andExpect(status().isOk());
    for (String id : ids.subList(3, ids.size()))
      treeWork(token, id, true, assignment.getId()).andExpect(status().isOk());
    var current = state(token);
    assertTrue(current.path("unlockedTopicIds").isEmpty());
    complete(token, "tree-basics").andExpect(status().isOk())
        .andExpect(jsonPath("$.mapEasyPassedLessonIds[0]").value("tree-basics"));
    for (String id : ids) assertFalse(current.path("completed").path(id).asBoolean(), id);
    Set<String> rules = new HashSet<>();
    current.path("lessonRules").forEach(rule -> rules.add(rule.path("id").asText()));
    assertTrue(rules.containsAll(ids));
    assertFalse(rules.contains("tree-traversal")); assertFalse(rules.contains("bst"));
    assertEquals(6, assignedCount(assignment.getId()));
    assertEquals(100L, store.student("enrollment", uid, cid, "Tree", "test").getProgressPercent());
    assertEquals(0, score(token));
    for (String retired : List.of("tree-traversal", "bst")) {
      complete(token, retired).andExpect(status().isNotFound());
      assertThrows(ApplicationException.class, () -> assignments.save(uid("instructor@algoventure.edu"), null,
          new SaveAssignmentRequest(cid, "Retired", "", AssignmentStatus.DRAFT, null, List.of(retired))));
    }
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void migrationPreservesLegacyProgressScoresEvidenceAndPublication() throws Exception {
    String email="old.tree@example.test",uid=store.id(),teacher=store.id(),cid=store.id(),aid=store.id(),removed=store.id();
    String config=store.encode(Map.of("prerequisites",List.of("tree-basics"),"timeLimit",120,"hintsAllowed",false,"starThresholds",List.of(10,20,30)));
    OffsetDateTime at=OffsetDateTime.parse("2026-01-02T03:04:05Z");
    historical.upgrade(9, () -> {
      historical.seedClassroom(uid,email,teacher,cid);
      oldAlgorithm("tree-basics","{}"); oldAlgorithm("bst-search",store.encode(Map.of("prerequisites",List.of("tree-traversal","bst"))));
      oldAlgorithm("tree-traversal",config); oldAlgorithm("bst",config);
      fixtures.update("UPDATE algorithms SET status='Draft' WHERE id='tree-traversal'");
      for(String lesson:List.of("tree-basics","tree-traversal","bst"))
        fixtures.update("INSERT INTO lesson_completions(id,user_id,lesson_id,stage) VALUES (?,?,?,1)",store.id(),uid,lesson);
      for(String id:List.of(aid,removed))
        fixtures.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES (?,?,?,'','Active',?,?,?)",
            id,cid,id,LocalDate.now().plusDays(7),store.encode(id.equals(aid)?List.of("tree-traversal","bst"):List.of("bst")),"{}");
      fixtures.update("INSERT INTO assignment_completions(assignment_id,user_id,lesson_id,completed_at) VALUES (?,?,'tree-traversal',?)",aid,uid,at);
      migration(); migration();
    }, () -> {
      String token=legacyToken(email);
      assertEquals(List.of("tree-dfs","tree-bfs"),jdbc.queryForList("SELECT algorithm_id FROM assignment_template_algorithms WHERE assignment_template_id=? ORDER BY sort_order",String.class,aid));
      assertEquals("Closed",fixtures.scalar("SELECT status FROM assignments WHERE id=?",String.class,removed));
      for(String id:List.of("tree-dfs","tree-bfs")) {
        assertEquals("Draft",fixtures.scalar("SELECT status FROM algorithms WHERE id=?",String.class,id));
        assertEquals(json.readTree(config),json.readTree(fixtures.scalar("SELECT config FROM algorithms WHERE id=?",String.class,id)));
        assertEquals(at.toInstant(),fixtures.scalar("SELECT completed_at FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=? AND lesson_id=?",OffsetDateTime.class,aid,uid,id).toInstant());
      }
      var prerequisiteConfig=(Map<?,?>)store.decode(fixtures.scalar("SELECT config FROM algorithms WHERE id='bst-search'",String.class));
      assertEquals(List.of("tree-dfs","tree-bfs"),prerequisiteConfig.get("prerequisites"));
      assertEquals(0,score(token));
      var progress=state(token).path("completed");
      assertTrue(progress.path("tree-dfs").asBoolean()); assertTrue(progress.path("tree-bfs").asBoolean());
      assertFalse(progress.has("bst")); assertFalse(progress.has("tree-traversal"));
      assertEquals(100L,store.student("enrollment",uid,cid,"Old Tree","test").getProgressPercent());
      mvc.perform(get("/api/learner/assignments/"+aid).header("Authorization",token)).andExpect(status().isOk())
          .andExpect(jsonPath("$.completedLessonIds.length()").value(2));
      fixtures.update("UPDATE algorithms SET status='Published' WHERE id IN ('tree-dfs','tree-bfs')");
      complete(token,"tree-dfs").andExpect(status().isOk());
      complete(token,"tree-bfs").andExpect(status().isOk());
      assertEquals(0,score(token));
      assertEquals(3,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NULL AND award_recorded AND user_id=?",Integer.class,uid));
      complete(token,"bst-search").andExpect(status().isOk());
    });
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void migrationKeepsExplicitNewLessonConfiguration() throws Exception {
    String config=store.encode(Map.of("prerequisites",List.of("tree-basics")));
    historical.upgrade(9, () -> {
      oldAlgorithm("tree-traversal",config);
      oldAlgorithm("tree-dfs",config);
      fixtures.update("UPDATE algorithms SET status='Draft',config=? WHERE id='tree-dfs'",config);
      migration(); migration();
    }, () -> {
      assertEquals("Draft",fixtures.scalar("SELECT status FROM algorithms WHERE id='tree-dfs'",String.class));
      assertEquals(json.readTree(config),json.readTree(fixtures.scalar("SELECT config FROM algorithms WHERE id='tree-dfs'",String.class)));
    });
  }

  private String legacyToken(String email) throws Exception {
    var response=mvc.perform(post("/api/game/auth/login").contentType("application/json")
        .content(json.writeValueAsString(Map.of("email",email,"password",HistoricalSchemaFixture.PASSWORD))))
        .andExpect(status().isOk()).andReturn().getResponse();
    return "Bearer "+json.readTree(response.getContentAsString()).path("token").asText();
  }

  private ResultActions selectionCompletion(String token, String assignmentId) throws Exception {
    var issue = post("/api/game/me/sort-challenges").header("Authorization", token).param("lessonId", "selection");
    if (assignmentId != null) issue.param("assignmentId", assignmentId);
    else issue.param("difficulty", "easy"); // A new learner has no personal unlocks for Selection Sort yet.
    var challenge = json.readTree(mvc.perform(issue).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    var cards = new ArrayList<Integer>();
    var input = SortOrder.normalize(SortOrder.values(challenge), SortOrder.issued(challenge));
    for (int id = 0; id < input.size(); id++) cards.add(id);
    var actions = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < cards.size() - 1; i++) {
      int minimum = i;
      for (int j = i + 1; j < cards.size(); j++)
        if (input.get(cards.get(j)) < input.get(cards.get(minimum))) minimum = j;
      if (minimum != i) {
        actions.add(Map.of("action", "select", "index", cards.get(minimum)));
        Collections.swap(cards, i, minimum);
      }
    }
    var completion = new HashMap<String, Object>(Map.of("clientAttemptId", challenge.path("clientAttemptId").asText(),
        "lessonId", "selection", "stage", 1, "actions", actions));
    if (assignmentId != null) completion.put("assignmentId", assignmentId);
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(completion)));
  }

  @Test void freeCompletionDoesNotCountForAnyAssignment() throws Exception {
    String token = learner("custom.isolation@example.test"), uid = uid("custom.isolation@example.test");
    String cid = classroom(uid), owner = uid("instructor@algoventure.edu");
    completion(uid, "bubble");
    String regular = assignments.save(owner, null, new SaveAssignmentRequest(cid, "Regular", "", AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("selection"))).getId();
    var customSort = new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, List.of(2, 1));
    customSort.setSortOrder("ascending");
    String custom = assignments.save(owner, null, new SaveAssignmentRequest(cid, "Custom", "", AssignmentStatus.ACTIVE, LocalDate.now().plusDays(7), List.of("selection"), Map.of("selection", customSort))).getId();
    String expired = assignments.save(owner, null, new SaveAssignmentRequest(cid, "Expired", "", AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("selection"))).getId();
    fixtures.update("UPDATE assignments SET due = DATE '2000-01-01' WHERE id = ?", expired);
    selectionCompletion(token, null).andExpect(status().isOk());
    assertEquals(0, assignedCount(regular)); assertEquals(0, assignedCount(custom)); assertEquals(0, assignedCount(expired));
    selectionCompletion(token, regular).andExpect(status().isOk());
    assertEquals(1, assignedCount(regular)); assertEquals(0, assignedCount(custom));
    selectionCompletion(token, custom).andExpect(status().isOk());
    assertEquals(1, assignedCount(custom)); assertEquals(0, assignedCount(expired));
  }
}
