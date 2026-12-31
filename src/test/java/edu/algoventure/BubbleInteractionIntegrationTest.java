package edu.algoventure;

import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.GameDifficulty;

import edu.algoventure.dto.request.AssignmentLessonConfigRequest;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.service.*;
import edu.algoventure.service.impl.BubbleNextActionService;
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
import java.time.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.ResultActions;

@Import({PersistenceFixture.class, ClassroomDeviceFixture.class})
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class BubbleInteractionIntegrationTest {
  // These existing replay proofs exercise ascending challenges explicitly.
  // Random policy and descending gameplay are covered by SortOrderIntegrationTest.
  @org.junit.jupiter.api.BeforeEach
  void useAscendingSortProofs() {
    transaction.executeWithoutResult(status -> fixtures.update("UPDATE algorithms SET difficulty='Hard',config=jsonb_set(config::jsonb, '{sortOrder}', '\"ascending\"'::jsonb)::text WHERE id IN ('bubble','selection','insertion','merge','quick')"));
  }

  @MockitoSpyBean edu.algoventure.integration.AdaptiveGateway adaptiveGateway;
  @Autowired PersistenceFixture fixtures;
  @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired PortalService store;
  @Autowired ClassroomJoinCodeService joinCodes;
  @Autowired ClassroomService classrooms; @Autowired AssignmentService assignments;
  @Autowired AccountService accounts;
  @Autowired JdbcTemplate jdbc;
  @Autowired jakarta.persistence.EntityManager entityManager;
  @Autowired LearningAttemptRepository attempts;
  @Autowired BubbleNextActionService nextActions;
  @Autowired CompletionRecordRepository lessonCompletions;
  @Autowired TransactionTemplate transaction;
  String register(String name) throws Exception {
    var result=mvc.perform(post("/api/game/auth/register").contentType("application/json").content(json.writeValueAsString(Map.of("email",name+"@example.test","password","Learner@12345","fullName","Log Learner")))).andExpect(status().isCreated()).andReturn();
    return "Bearer "+json.readTree(result.getResponse().getContentAsString()).path("token").asText();
  }
  Map<String,Object> header(List<Integer> input,List<Map<String,Object>> events) {
    var value=new LinkedHashMap<String,Object>();
    value.putAll(Map.of("schemaVersion",1,"engineVersion","bubble-v1","lessonId","bubble","mode","play","source","map","difficulty","easy","input",input,"startedAt","2026-11-02T00:00:00Z","events",events));
    return value;
  }
  Map<String,Object> event(int sequence,String kind,int elapsed) {
    return new LinkedHashMap<>(Map.of("eventId",UUID.randomUUID(),"sequence",sequence,"kind",kind,"elapsedMs",elapsed,"occurredAt","2026-11-02T00:00:01Z"));
  }
  Map<String,Object> move(BubbleTrace trace,int seq,int item,int target) {
    var e=event(seq,"move",seq*100);
    e.putAll(Map.of("itemId",item,"targetIndex",target,"inputMethod","keyboard","before",trace.snapshot()));
    trace.move(item,target); return e;
  }
  ResultActions upload(String token,UUID id,Map<String,Object> value) throws Exception {
    return mvc.perform(put("/api/game/me/learning-attempts/"+id).header("Authorization",token).contentType("application/json").content(json.writeValueAsString(value)));
  }
  JsonNode read(String token,UUID id,String suffix) throws Exception {
    return json.readTree(mvc.perform(get("/api/game/me/learning-attempts/"+id+suffix).header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }

  @Test void completedBubblePersistsClientTimeScoreAtEveryDifficulty() throws Exception {
    String email = "bubble.time.score", token = register(email);
    String uid = accounts.byEmail(email + "@example.test").id();
    for (String difficulty : List.of("easy", "medium", "hard")) {
      var input = List.of(3, 1, 2);
      var trace = new BubbleTrace(input);
      var events = new ArrayList<Map<String, Object>>();
      while (!trace.done())
        events.add(move(trace, events.size() + 1, trace.items().get(trace.pair()).getId(), trace.pair() + 1));
      var body = header(input, events);
      body.put("difficulty", difficulty);
      UUID id = UUID.randomUUID();
      upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").doesNotExist());
      var completed = event(events.size() + 1, "completed", 150_000);
      completed.put("clientTimeScore", 500);
      events.add(completed);
      for (int retry = 0; retry < 2; retry++)
        upload(token, id, body).andExpect(status().isOk()).andExpect(jsonPath("$.clientTimeScore").value(500));
      var saved = read(token, id, "");
      assertEquals(difficulty, saved.path("metadata").path("difficulty").asText());
      assertEquals(500, saved.path("clientTimeScore").asInt());
      assertEquals(500, saved.path("events").get(events.size() - 1).path("event").path("clientTimeScore").asInt());
      assertEquals(500, fixtures.scalar("SELECT client_time_score FROM learning_attempts WHERE user_id=? AND client_attempt_id=?",
          Integer.class, uid, id.toString()));
    }
  }

  @Test void gameplayTraceAppendsAcrossRetriesWithoutBecomingBubbleEvidence() throws Exception {
    String token = register("gameplay.log"), stranger = register("gameplay.stranger");
    UUID id = UUID.randomUUID();
    String path = "/api/game/me/learning-attempts/" + id;
    var action = event(1, "action", 100);
    action.put("action", "pop");
    action.put("details", Map.of("value", 3, "correct", true));
    var payload = new LinkedHashMap<String, Object>(Map.of("schemaVersion", 1, "engineVersion", "gameplay-v1",
        "lessonId", "stack-pop", "mode", "play", "source", "map", "difficulty", "easy", "stage", 1,
        "startedAt", "2026-11-02T00:00:00Z", "events", List.of(action)));
    mvc.perform(put(path).param("format", "gameplay-v1").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
    // A client upgrade can resume an upload created before difficulty advice was retired.
    entityManager.flush();
    entityManager.clear();
    assertEquals(1, jdbc.update("""
        update learning_attempts set metadata=(metadata::jsonb ||
           jsonb_build_object('difficultyRecommendationId', ?::text))::text
        where client_attempt_id=?
        """, UUID.randomUUID().toString(), id.toString()));
    String prefix = json.writeValueAsString(payload);
    var complete = event(2, "completed", 200);
    payload.put("events", List.of(action, complete));
    mvc.perform(put(path).param("format", "gameplay-v1").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"));
    mvc.perform(put(path).param("format", "gameplay-v1").header("Authorization", token).contentType("application/json")
        .content(prefix)).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(2));
    assertEquals("pop", read(token, id, "").path("events").get(0).path("event").path("action").asText());
    assertEquals("not_available", read(token, id, "/observations").path("modelStatus").asText());
    mvc.perform(get(path).header("Authorization", stranger)).andExpect(status().isNotFound());
    action.put("details", Map.of("value", 4));
    mvc.perform(put(path).param("format", "gameplay-v1").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(payload))).andExpect(status().isConflict());
  }

  @Test void assignedBubbleRecoversTheSameUnexpiredBoardAndPermitsIndependentRetries() throws Exception {
    String token = register("bubble.retry"), stranger = register("bubble.retry-other");
    String uid = accounts.byEmail("bubble.retry@example.test").id();
    String owner = accounts.byEmail("instructor@algoventure.edu").id();
    var room = classrooms.save(owner, null, new SaveClassroomRequest("Retry", "", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), room.getId(), uid);
    var config = Map.of("bubble", new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, List.of(3, -1, 2)));
    var assignment = assignments.save(owner, null, new SaveAssignmentRequest(room.getId(), "Recover", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"), config)).getId();
    var other = assignments.save(owner, null, new SaveAssignmentRequest(room.getId(), "Other", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"), config)).getId();
    String key = UUID.randomUUID().toString();
    String path = "/api/game/me/bubble-challenges";
    var request = post(path).param("assignmentId", assignment).param("clientRequestId", key).header("Authorization", token);
    var issued = json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    String id = issued.get("clientAttemptId").asText();
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '5 seconds' WHERE id=?", id);
    var recovered = json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    for (String field : List.of("clientAttemptId", "input", "difficulty", "timeLimitSeconds", "sortOrder"))
      assertEquals(issued.get(field), recovered.get(field), field);
    assertTrue(recovered.get("elapsedSinceIssueMs").asLong() >= 4000);
    mvc.perform(post(path).param("assignmentId", assignment).param("clientRequestId", UUID.randomUUID().toString())
        .header("Authorization", token)).andExpect(status().isCreated());
    mvc.perform(post(path).param("assignmentId", other).param("clientRequestId", key)
        .header("Authorization", token)).andExpect(status().isConflict());
    mvc.perform(post(path).param("assignmentId", assignment).param("clientRequestId", key)
        .header("Authorization", stranger)).andExpect(status().isNotFound());
    assertEquals(2, fixtures.scalar("SELECT count(*) FROM game_challenges WHERE user_id=? AND assignment_id=?", Integer.class, uid, assignment));
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '61 seconds' WHERE id=?", id);
    mvc.perform(request).andExpect(status().isConflict());
  }

  @Test void assignedBubbleUsesTeacherInputClockAndIsolatedCompletion() throws Exception {
    String token=register("bubble.custom"), stranger=register("bubble.custom-other");
    String owner=fixtures.scalar("SELECT id FROM app_users WHERE email='instructor@algoventure.edu'",String.class);
    String uid=fixtures.scalar("SELECT id FROM app_users WHERE email='bubble.custom@example.test'",String.class);
    var c=classrooms.save(owner,null,new SaveClassroomRequest("Custom","", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",store.id(),c.getId(),uid);
    var a=assignments.save(owner,null,new SaveAssignmentRequest(c.getId(),"Custom","",AssignmentStatus.ACTIVE,LocalDate.now().plusDays(1),List.of("bubble"),Map.of("bubble",new AssignmentLessonConfigRequest(60,GameDifficulty.EASY,List.of(3,-1,2)))));
    String assignment=a.getId();
    // A legacy manual delivery can still contain the old technical level.
    entityManager.flush();
    fixtures.update("UPDATE assignments SET delivered_lesson_configs=jsonb_set(delivered_lesson_configs::jsonb, '{bubble,difficulty}', to_jsonb('easy'::text))::text WHERE id=?", assignment);
    entityManager.clear();
    assertEquals("easy", fixtures.scalar("SELECT delivered_lesson_configs::jsonb #>> '{bubble,difficulty}' FROM assignments WHERE id=?",String.class,assignment));
    mvc.perform(get("/api/learner/assignments/"+assignment).header("Authorization",token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.lessonConfigs.bubble.difficulty").doesNotExist());
    mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId",assignment).header("Authorization",stranger)).andExpect(status().isNotFound());
    mvc.perform(get("/api/learner/assignments/"+assignment).header("Authorization",token)).andExpect(status().isOk()).andExpect(jsonPath("$.lessonConfigs.bubble.timeLimitSeconds").value(60));
    var issueRequest = post("/api/game/me/bubble-challenges").param("assignmentId",assignment)
        .param("clientRequestId", UUID.randomUUID().toString()).header("Authorization",token);
    var issued=json.readTree(mvc.perform(issueRequest).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID id=UUID.fromString(issued.path("clientAttemptId").asText());
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '2 seconds' WHERE id=?", id.toString());
    assertEquals(json.valueToTree(List.of(3,-1,2)),issued.path("input"));
    assertFalse(issued.hasNonNull("difficulty"), "Manual input must not advertise an engine difficulty");
    assertEquals(60, issued.path("timeLimitSeconds").asInt());
    var trace=new BubbleTrace(List.of(3,-1,2)); var events=new ArrayList<Map<String,Object>>();
    while(!trace.done()) events.add(move(trace,events.size()+1,trace.items().get(trace.pair()).getId(),trace.pair()+1));
    events.add(event(events.size()+1,"completed",1000));
    var log=header(List.of(3,-1,2),events); log.put("source","classroom");log.put("assignmentId",assignment);
    upload(token,id,log).andExpect(status().isOk());
    mvc.perform(issueRequest).andExpect(status().isConflict());
    var outcome = read(token,id,"").path("events").get(events.size()-1).path("evaluation").path("attemptOutcome");
    assertEquals("issued_completion_replay", outcome.path("evidence").asText());
    var claim=Map.of("clientAttemptId",id,"lessonId","bubble","stage",1,"assignmentId",assignment);
    var otherAssignment = assignments.save(owner, null, new SaveAssignmentRequest(c.getId(), "Other Bubble", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble")));
    submitBubble(token, id, otherAssignment.getId()).andExpect(status().isBadRequest());
    for(int i=0;i<2;i++) mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(json.writeValueAsString(claim))).andExpect(status().isOk()).andExpect(jsonPath("$.completed.bubble").doesNotExist());
    assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=?",Integer.class,assignment));
    assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE receipt_recorded AND user_id=? AND assignment_id=?",
        Integer.class, uid, assignment));
    assertEquals(0, fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=?", Integer.class, uid));
    mvc.perform(post("/api/game/me/completions").header("Authorization",token).contentType("application/json").content(json.writeValueAsString(Map.of("clientAttemptId",id,"lessonId","bubble","stage",1)))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId", assignment)
        .header("Authorization", token)).andExpect(status().isCreated());
    String timeoutAssignment = assignments.save(owner, null, new SaveAssignmentRequest(c.getId(), "Timeout Bubble", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"),
        Map.of("bubble", new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, List.of(3,-1,2))))).getId();
    var timeout=json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId",timeoutAssignment)
        .header("Authorization",token)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID expiredId = UUID.fromString(timeout.path("clientAttemptId").asText());
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp() - INTERVAL '61 seconds' WHERE id=?", expiredId.toString());
    var end=event(1,"timed_out",60000);end.put("reason","timeout");
    var timeoutLog=header(List.of(3,-1,2),List.of(end));timeoutLog.put("source","classroom");timeoutLog.put("assignmentId",timeoutAssignment);
    upload(token,expiredId,timeoutLog).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("timed_out"));
    assertEquals("issued_timeout_replay", read(token,expiredId,"").path("events").get(0).path("evaluation").path("attemptOutcome").path("evidence").asText());
    mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId", timeoutAssignment)
        .header("Authorization", token)).andExpect(status().isCreated());
  }

  @Test void verifiedClassroomBubbleRecordsItsReceiptBeforePostEvenIfTheDeadlineIntervenes() throws Exception {
    String token = register("bubble.cutoff");
    String uid = accounts.byEmail("bubble.cutoff@example.test").id();
    String owner = accounts.byEmail("instructor@algoventure.edu").id();
    var room = classrooms.save(owner, null, new SaveClassroomRequest("Bubble clock", "", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), room.getId(), uid);
    var input = List.of(3, -1, 2);
    var work = assignments.save(owner, null, new SaveAssignmentRequest(room.getId(), "Bubble receipt", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"),
        Map.of("bubble", new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, input)))).getId();
    var id = issueAssignedBubble(token, work);
    var trace = new BubbleTrace(input);
    var events = new ArrayList<Map<String, Object>>();
    while (!trace.done()) events.add(move(trace, events.size()+1, trace.items().get(trace.pair()).getId(), trace.pair()+1));
    events.add(event(events.size()+1, "completed", 1000));
    var completed = header(input, events);
    completed.put("source", "classroom");
    completed.put("assignmentId", work);
    completed.put("timingRulesVersion", 1);
    upload(token, id, completed).andExpect(status().isOk());
    assertEquals(983, jdbc.queryForObject("""
        select score from accepted_attempts where user_id=? and assignment_id=? and receipt_recorded
        """, Integer.class, uid, work));
    var late = issueAssignedBubble(token, work);
    entityManager.flush();
    // Force the accepted receipt to rely on its separately verified terminal log.
    assertEquals(1, jdbc.update("""
        update accepted_attempts set score=null,time_score=null where assignment_id=? and receipt_recorded
        """, work));
    jdbc.update("update assignments set due='2020-01-01' where id=?",work);
    entityManager.clear();
    upload(token, id, completed).andExpect(status().isOk());
    submitBubble(token, id, work).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore.score").value(983));
    mvc.perform(get("/api/learner/assignments/"+work).header("Authorization",token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.score").value(98.3));
    upload(token, late, completed).andExpect(status().isBadRequest());
    assertEquals(1, jdbc.queryForObject("select count(*) from accepted_attempts where assignment_id=?", Integer.class, work));
    assertEquals(1, jdbc.queryForObject("select count(*) from classroom_notices where work_id=? and kind='SET_COMPLETED'",
        Integer.class, work));
  }

  @ParameterizedTest
  @CsvSource({
      // Client active ms, seconds to upload, start of 5s pause, charged seconds, score.
      "15000, 15,  3, 10, 833", // missed the maintenance poll
      "15000, 25,  3, 10, 833", // same play, ten seconds in transit
      "10000, 25,  3, 10, 833", // client has already deducted the pause
      "15000, 25, 17, 15, 750", // maintenance started after completion
      "10000, 25, 17, 15, 750"  // time hidden during play is still charged
  })
  void classroomBubbleScoreAndInstructorDurationUseOnlyPausesDuringPlay(
      int activeMs, int uploadSeconds, int pauseStart, int chargedSeconds, int score) throws Exception {
    String token = register("bubble.pause");
    String uid = accounts.byEmail("bubble.pause@example.test").id();
    String teacher = "instructor@algoventure.edu";
    String owner = accounts.byEmail(teacher).id();
    var room = classrooms.save(owner, null, new SaveClassroomRequest("Bubble timing", "", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), room.getId(), uid);
    var input = List.of(3, -1, 2);
    var work = assignments.save(owner, null, new SaveAssignmentRequest(room.getId(), "Bubble timing", "",
        AssignmentStatus.ACTIVE, LocalDate.now().plusDays(1), List.of("bubble"),
        Map.of("bubble", new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, input)))).getId();
    var id = issueAssignedBubble(token, work);
    entityManager.flush();
    jdbc.update("update game_challenges set issued_at=clock_timestamp() - ? * interval '1 second' where id=?",
        uploadSeconds, id.toString());
    jdbc.update("""
        insert into classroom_pauses(scope,started_at,ended_at)
        select ?, issued_at + ? * interval '1 second', issued_at + ? * interval '1 second'
        from game_challenges where id=?
        """, "class:" + room.getId(), pauseStart, pauseStart + 5, id.toString());
    entityManager.clear();

    var trace = new BubbleTrace(input);
    var events = new ArrayList<Map<String, Object>>();
    while (!trace.done()) events.add(move(trace, events.size()+1, trace.items().get(trace.pair()).getId(), trace.pair()+1));
    var terminal = event(events.size()+1, "completed", activeMs);
    terminal.put("rawElapsedSinceIssueMs", 15_000L);
    events.add(terminal);
    var log = header(input, events);
    log.put("source", "classroom");
    log.put("assignmentId", work);
    log.put("timingRulesVersion", 1);
    for (int retry = 0; retry < 2; retry++) {
      upload(token, id, log).andExpect(status().isOk())
          .andExpect(jsonPath("$.acknowledgedSequence").value(events.size()));
      assertEquals(score, jdbc.queryForObject("""
          select time_score from accepted_attempts where user_id=? and assignment_id=? and receipt_recorded
          """, Integer.class, uid, work));
      assertEquals(score >= 800 ? 1 : 0, jdbc.queryForObject("""
          select count(*) from player_achievements where user_id=? and client_attempt_id=? and achievement_id='three-stars'
          """,Integer.class,uid,id.toString()));
      submitBubble(token, id, work).andExpect(status().isOk()).andExpect(jsonPath("$.attemptScore.timeScore").value(score));
    }
    var session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
        .content(json.writeValueAsString(Map.of("email", teacher, "password", "Instructor@Test123"))))
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    mvc.perform(get("/api/instructor/classes/{cid}/assignments/{work}/results/statistics", room.getId(), work)
            .session(session))
        .andExpect(status().isOk()).andExpect(jsonPath("$.attempts").value(1))
        .andExpect(jsonPath("$.timedAttempts").value(1))
        .andExpect(jsonPath("$.totalDurationSeconds").value((double) chargedSeconds))
        .andExpect(jsonPath("$.averageDurationSeconds").value((double) chargedSeconds));
  }

  @Test void closedCustomBubbleRetainsAcceptedResultAndBlocksInFlightEvidence() throws Exception {
    String token = register("bubble.closed");
    String uid = accounts.byEmail("bubble.closed@example.test").id();
    String teacher = accounts.byEmail("instructor@algoventure.edu").id();
    var classroom = classrooms.save(teacher, null,
        new SaveClassroomRequest("Closed custom Bubble", "", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), classroom.getId(), uid);
    var input = List.of(3, -1, 2);
    String assignment = assignments.save(teacher, null,
        new SaveAssignmentRequest(classroom.getId(), "Custom", "", AssignmentStatus.ACTIVE,
            LocalDate.now().plusDays(1), List.of("bubble"),
            Map.of("bubble", new AssignmentLessonConfigRequest(60, GameDifficulty.EASY, input)))).getId();

    var accepted = issueAssignedBubble(token, assignment);
    var pending = UUID.randomUUID();
    fixtures.update("""
        INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at,time_limit_seconds)
        SELECT ?,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at,time_limit_seconds
        FROM game_challenges WHERE id=?
        """, pending.toString(), accepted.toString());
    var trace = new BubbleTrace(input);
    var events = new ArrayList<Map<String, Object>>();
    while (!trace.done()) events.add(move(trace, events.size() + 1, trace.items().get(trace.pair()).getId(), trace.pair() + 1));
    events.add(event(events.size() + 1, "completed", 1000));
    var complete = header(input, events);
    complete.put("source", "classroom");
    complete.put("assignmentId", assignment);
    var prefix = new LinkedHashMap<>(complete);
    prefix.put("events", events.subList(0, 1));
    upload(token, pending, prefix).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
    upload(token, accepted, complete).andExpect(status().isOk());
    submitBubble(token, accepted, assignment).andExpect(status().isOk());

    assignments.close(teacher, assignment);
    submitBubble(token, accepted, assignment).andExpect(status().isOk());
    submitBubble(token, pending, assignment).andExpect(status().isConflict());
    upload(token, accepted, complete).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"));
    upload(token, pending, complete).andExpect(status().isConflict());
    upload(token, pending, prefix).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(1));
    assertEquals(1, fixtures.scalar("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=?", Integer.class, assignment));
  }

  private UUID issueAssignedBubble(String token, String assignment) throws Exception {
    var response = mvc.perform(post("/api/game/me/bubble-challenges").param("assignmentId", assignment)
        .header("Authorization", token)).andExpect(status().isCreated()).andReturn().getResponse();
    return UUID.fromString(json.readTree(response.getContentAsString()).path("clientAttemptId").asText());
  }

  @Test void completionRequiresTheOwnersReplayedHardAttempt() throws Exception {
    String owner=register("bubble.credit"), other=register("bubble.other-credit");
    var issued=json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").header("Authorization",owner))
      .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    UUID id=UUID.fromString(issued.path("clientAttemptId").asText());
    assertFalse(issued.has("difficulty"));
    assertFalse(issued.has("timeLimitSeconds"));
    var body=json.writeValueAsString(Map.of("lessonId","bubble","stage",1,"clientAttemptId",id));
    var claim=post("/api/game/me/completions").contentType("application/json").content(body);
    mvc.perform(claim.header("Authorization",owner)).andExpect(status().isBadRequest());
    var altered=header(List.of(2,1,3,4,5,6,7,8),List.of());
    altered.put("difficulty","hard");
    upload(owner,id,altered).andExpect(status().isBadRequest());
    upload(other,id,altered).andExpect(status().isNotFound());
    var input=new ArrayList<Integer>();
    issued.path("input").forEach(value -> input.add(value.asInt()));
    var trace=new BubbleTrace(input);
    var events=new ArrayList<Map<String,Object>>();
    while(!trace.done()) events.add(move(trace,events.size()+1,trace.items().get(trace.pair()).getId(),trace.pair()+1));
    assertTrue(events.size()>=8);
    events.add(event(events.size()+1,"completed",(events.size()+1)*100));
    var log=header(input,events);
    log.put("difficulty","hard");
    upload(owner,id,log).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"));
    mvc.perform(post("/api/game/me/completions").header("Authorization",other).contentType("application/json").content(body))
      .andExpect(status().isBadRequest());
    for(int i=0;i<2;i++) mvc.perform(claim).andExpect(status().isOk()).andExpect(jsonPath("$.completed.bubble").value(true));
    assertEquals(1,fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND client_attempt_id=?",Integer.class,id.toString()));
  }

  @Test void configuredChallengeTimerIsKeptWhenAnAdminEditsTheLessonDuringPlay() throws Exception {
    String token = register("bubble.timer-snapshot");
    fixtures.update("UPDATE algorithms SET config=? WHERE id='bubble'", "{\"timeLimit\":137}");
    var issued = json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").header("Authorization", token))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(137))
        .andReturn().getResponse().getContentAsString());
    var input = new ArrayList<Integer>();
    issued.path("input").forEach(value -> input.add(value.asInt()));
    var id = UUID.fromString(issued.path("clientAttemptId").asText());

    fixtures.update("UPDATE algorithms SET config=? WHERE id='bubble'", "{\"timeLimit\":95}");
    var timeout = event(1, "timed_out", 137000);
    timeout.put("reason", "timeout");
    var log = header(input, List.of(timeout));
    log.put("difficulty", "hard");
    log.put("sortOrder", issued.path("sortOrder").asText());
    log.put("timeLimitSeconds", 95);
    upload(token, id, log).andExpect(status().isBadRequest());
    log.put("timeLimitSeconds", 137);
    upload(token, id, log).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("timed_out"));
    mvc.perform(post("/api/game/me/bubble-challenges").header("Authorization", token))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.timeLimitSeconds").value(95));
  }

  @Test void easyUnlocksSelectionAndKeepsSimpleKtReplaySeparateFromDifficultyProgression() throws Exception {
    String token = register("bubble.adaptive-unlock");
    fixtures.update("UPDATE feature_toggles SET enabled=true WHERE id = 'practice'");
    var issued = json.readTree(mvc.perform(post("/api/game/me/bubble-challenges").param("difficulty", "easy").param("adaptiveWarmup", "true")
        .header("Authorization", token)).andExpect(status().isCreated())
        .andExpect(jsonPath("$.difficulty").value("easy")).andExpect(jsonPath("$.input.length()").value(5))
        .andReturn().getResponse().getContentAsString());
    var attemptId = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = new ArrayList<Integer>();
    issued.path("input").forEach(value -> input.add(value.asInt()));
    var trace = new BubbleTrace(input);
    var events = new ArrayList<Map<String, Object>>();
    while (!trace.done()) events.add(move(trace, events.size() + 1, trace.items().get(trace.pair()).getId(), trace.pair() + 1));
    events.add(event(events.size() + 1, "completed", 12000));
    fixtures.update("UPDATE game_challenges SET issued_at=clock_timestamp()-INTERVAL '13 seconds' WHERE id=?", attemptId.toString());
    upload(token, attemptId, header(input, events)).andExpect(status().isOk())
        .andExpect(jsonPath("$.newlyUnlockedLessonId").value("selection"));
    mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(Map.of("lessonId", "bubble", "clientAttemptId", attemptId, "stage", 1))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.completed.bubble").value(true))
        .andExpect(jsonPath("$.unlockedTopicIds").isEmpty()).andExpect(jsonPath("$.newlyUnlockedLessonId").value("selection"))
        .andExpect(jsonPath("$.bubbleDifficulties.length()").value(1))
        .andExpect(jsonPath("$.bubbleDifficulties[0]").value("easy"));

    org.mockito.Mockito.doReturn(new AdaptiveGateway.Result("ready", "bubble-8-v2", .72,
        "calibrated-fixture", "target-correctness-v1:0.70", "experimental_target_correctness",
        1, 0, "first_swap_opportunity", "bubble-board-v1", "bubble", "fixture", false, "simplekt"))
        .when(adaptiveGateway).recommend(org.mockito.ArgumentMatchers.any(AdaptiveGateway.Request.class));
    var nextPath = "/api/game/me/bubble-next-actions/" + attemptId;
    for (int retry = 0; retry < 2; retry++) {
      mvc.perform(post(nextPath).header("Authorization", token)).andExpect(status().isOk())
          .andExpect(jsonPath("$.targetDifficulty").value("medium")).andExpect(jsonPath("$.source").value("rules"))
          .andExpect(jsonPath("$.replay.exerciseId").value("bubble-8-v2"))
          .andExpect(jsonPath("$.replay.predictedCorrectness").value(.72)).andExpect(jsonPath("$.elapsedSeconds").value(12));
    }
    org.mockito.Mockito.verify(adaptiveGateway).recommend(org.mockito.ArgumentMatchers.any(AdaptiveGateway.Request.class));
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.bubbleNextAction.attemptId").value(attemptId.toString()))
        .andExpect(jsonPath("$.selectionStarted").value(false));
    mvc.perform(post("/api/game/me/bubble-challenges").param("difficulty", "hard").header("Authorization", token))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.input.length()").value(8));
    mvc.perform(post(nextPath).header("Authorization", register("bubble.adaptive-other"))).andExpect(status().isNotFound());
  }

  @Test void easyTimeoutRecommendsDemoAndRetryWithoutUnlocking() throws Exception {
    String token = register("bubble.adaptive-timeout");
    UUID attemptId = UUID.fromString("ad000000-0000-4000-8000-000000000001");
    var timeout = event(1, "timed_out", 300000);
    timeout.put("reason", "timeout");
    upload(token, attemptId, header(List.of(4, 1, 3, 2, 5), List.of(timeout))).andExpect(status().isOk());
    // The Unity outbox can request the next action after newer attempts have synced.
    fixtures.update("""
        INSERT INTO learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, received_at, status)
        SELECT user_id, CAST(gen_random_uuid() AS text), lesson_id, metadata, started_at,
               received_at + INTERVAL '1 second', status
        FROM learning_attempts CROSS JOIN generate_series(1, 60)
        WHERE user_id=? AND client_attempt_id=?
        """, accounts.byEmail("bubble.adaptive-timeout@example.test").id(), attemptId.toString());
    mvc.perform(post("/api/game/me/bubble-next-actions/" + attemptId).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("demo"))
        .andExpect(jsonPath("$.targetDifficulty").value("easy")).andExpect(jsonPath("$.source").value("rules"));
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.completed.bubble").doesNotExist())
        .andExpect(jsonPath("$.bubbleDifficulties.length()").value(0));
    UUID laterId = UUID.fromString("ad000000-0000-4000-8000-000000000002");
    upload(token, laterId, header(List.of(4, 1, 3, 2, 5), List.of(timeout))).andExpect(status().isOk());
    String owner = accounts.byEmail("bubble.adaptive-timeout@example.test").id();
    fixtures.update("""
        UPDATE learning_attempts SET received_at = (SELECT received_at FROM learning_attempts
          WHERE user_id=? AND client_attempt_id=?) WHERE user_id=? AND client_attempt_id=?
        """, owner, attemptId.toString(), owner, laterId.toString());
    mvc.perform(post("/api/game/me/bubble-next-actions/" + laterId).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.attemptId").value(laterId.toString()));
    mvc.perform(post("/api/game/me/bubble-next-actions/" + attemptId).header("Authorization", token))
        .andExpect(status().isOk()).andExpect(jsonPath("$.attemptId").value(laterId.toString()));
  }

  @Test void adviceSavedDuringInferenceSurvivesTheLateWriterAndAnAttemptFlush() throws Exception {
    String token = register("bubble.advice-race");
    String owner = accounts.byEmail("bubble.advice-race@example.test").id();
    UUID id = UUID.randomUUID();
    var timeout = event(1, "timed_out", 300000);
    timeout.put("reason", "timeout");
    upload(token, id, header(List.of(4, 1, 3, 2, 5), List.of(timeout))).andExpect(status().isOk());
    var attempt = attempts.findById(new LearningAttemptId(owner, id.toString())).orElseThrow();
    var delayed = org.mockito.Mockito.mock(AdaptiveService.class);
    org.mockito.Mockito.when(delayed.recommendBubbleReplay(owner, id, GameDifficulty.EASY)).thenAnswer(call -> {
      nextActions.record(owner, id.toString());
      return new BubbleNextActionResponse.Replay("late", 1, "easy", List.of(4, 1, 3, 2, 5),
          "late", "model", "simplekt", "policy", "first_swap_opportunity", .7);
    });
    new BubbleNextActionService(jdbc, attempts, store, delayed).record(owner, id.toString());
    attempt.acknowledge(attempt.getStatus(), attempt.getEventCount(), attempt.getClientTimeScore());
    attempts.saveAndFlush(attempt);
    mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk())
        .andExpect(jsonPath("$.bubbleNextAction.attemptId").value(id.toString()))
        .andExpect(jsonPath("$.bubbleNextAction.kind").value("demo"))
        .andExpect(jsonPath("$.bubbleNextAction.replay").doesNotExist());
  }

  @Test
  void standardBubbleRequiresASeparateVerifiedAttemptForEachAssignment() throws Exception {
    String token = register("bubble.assignment-scope");
    String learner = accounts.byEmail("bubble.assignment-scope@example.test").id();
    String teacher = accounts.byEmail("instructor@algoventure.edu").id();
    var classroom = classrooms.save(teacher, null,
        new SaveClassroomRequest("Separate Bubble assignments", "", ClassroomLevel.BASIC));
    fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", store.id(), classroom.getId(), learner);
    var due = LocalDate.now().plusDays(7);
    String first = assignments.save(teacher, null, new SaveAssignmentRequest(classroom.getId(), "Bubble A", "",
        AssignmentStatus.ACTIVE, due, List.of("bubble"))).getId();
    String second = assignments.save(teacher, null, new SaveAssignmentRequest(classroom.getId(), "Bubble B", "",
        AssignmentStatus.ACTIVE, due, List.of("bubble"))).getId();

    UUID firstAttempt = verifiedHardAttempt(token, first);
    submitBubble(token, firstAttempt, second).andExpect(status().isBadRequest());
    submitBubble(token, firstAttempt, first).andExpect(status().isOk());
    submitBubble(token, firstAttempt, first).andExpect(status().isOk());
    assertEquals(1, lessonCompletions.findAllByAssignmentIdAndUserId(first, learner).size());
    assertTrue(lessonCompletions.findAllByAssignmentIdAndUserId(second, learner).isEmpty());
    submitBubble(token, firstAttempt, second).andExpect(status().isBadRequest());

    UUID secondAttempt = verifiedHardAttempt(token, second);
    submitBubble(token, secondAttempt, second).andExpect(status().isOk());
    assertEquals(1, lessonCompletions.findAllByAssignmentIdAndUserId(second, learner).size());
    assertTrue(lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(learner).isEmpty());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void concurrentRetriesAndSeparateVerifiedAttemptsAwardOneCompletion() throws Exception {
    String suffix = UUID.randomUUID().toString();
    String name = "bubble.concurrent-" + suffix;
    String token = register(name);
    String learner = accounts.byEmail(name + "@example.test").id();
    String instructor = accounts.byEmail("instructor@algoventure.edu").id();
    var classroom = classrooms.save(instructor, null,
        new SaveClassroomRequest("Concurrent Bubble " + suffix, "", ClassroomLevel.BASIC));
    try {
      String code = joinCodes.issue(instructor, classroom.getId()).code();
      mvc.perform(post("/api/learner/classes/join").header("Authorization", token).contentType("application/json")
          .content(json.writeValueAsString(Map.of("code", code)))).andExpect(status().isCreated());
      String assignmentId = assignments.save(instructor, null,
          new SaveAssignmentRequest(classroom.getId(), "Bubble " + suffix, "", AssignmentStatus.ACTIVE,
              LocalDate.now().plusDays(1), List.of("bubble"))).getId();
      UUID mapAttempt = verifiedHardAttempt(token, null);
      UUID classAttempt = verifiedHardAttempt(token, assignmentId);
      submitBubble(token, mapAttempt, assignmentId).andExpect(status().isBadRequest());
      submitBubble(token, classAttempt, null).andExpect(status().isBadRequest());

      submitConcurrently(token, mapAttempt, classAttempt, assignmentId);

      assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM accepted_attempts WHERE receipt_recorded AND user_id=?", Integer.class, learner));
      assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=?", Integer.class, learner));
      assertEquals(1, lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(learner).size());
      assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND award_recorded AND assignment_id=? AND user_id=?",
          Integer.class, assignmentId, learner));
      assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM completion_records WHERE assignment_id IS NOT NULL AND progress_recorded AND assignment_id=? AND user_id=?",
          Integer.class, assignmentId, learner));
      submitBubble(token, mapAttempt, assignmentId).andExpect(status().isBadRequest());
    } finally {
      transaction.executeWithoutResult(status -> {
        var ownedTemplates=jdbc.queryForList("SELECT assignment_template_id FROM assignments WHERE class_id=?",String.class,classroom.getId());
        jdbc.update("DELETE FROM player_achievements WHERE user_id=?", learner);
        jdbc.update("DELETE FROM accepted_attempts WHERE user_id=?", learner);
        jdbc.update("DELETE FROM completion_records WHERE user_id=?", learner);
        jdbc.update("DELETE FROM learning_attempts WHERE user_id=?", learner);
        jdbc.update("DELETE FROM game_challenges WHERE user_id=?", learner);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", learner);
        jdbc.update("DELETE FROM classrooms WHERE id=?", classroom.getId());
        for(String template:ownedTemplates) {
          jdbc.update("DELETE FROM assignment_template_algorithms WHERE assignment_template_id=?",template);
          jdbc.update("DELETE FROM assignment_templates WHERE id=?",template);
        }
        jdbc.update("DELETE FROM app_users WHERE id=?", learner);
      });
    }
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void receiptWriteFailureRollsBackCompletionAndAllowsTheSameAttemptToRetry() throws Exception {
    String suffix = UUID.randomUUID().toString().replace("-", "");
    String name = "bubble.rollback-" + suffix;
    String token = register(name);
    String learner = accounts.byEmail(name + "@example.test").id();
    String fault = "receipt_fault_" + suffix;
    var tables = List.of("player_achievements", "accepted_attempts", "completion_records",
        "lesson_progress", "learner_activity_days");
    try {
      UUID attempt = verifiedHardAttempt(token, null);
      // Fail the final insert using PostgreSQL itself, after Hibernate has flushed earlier writes.
      jdbc.execute("ALTER TABLE accepted_attempts ADD CONSTRAINT " + fault
          + " CHECK (client_attempt_id <> '" + attempt + "') NOT VALID");
      try {
        submitBubble(token, attempt, null).andExpect(status().isConflict());
      } finally {
        jdbc.execute("ALTER TABLE accepted_attempts DROP CONSTRAINT " + fault);
      }
      for (String table : tables) {
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=?",
            Integer.class, learner), table);
      }
      assertTrue(lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(learner).isEmpty());
      assertEquals(1, jdbc.queryForObject("""
          SELECT count(*) FROM learning_attempts WHERE user_id=? AND client_attempt_id=? AND status='completed'
          """, Integer.class, learner, attempt.toString()));

      for (int retry = 0; retry < 2; retry++) {
        submitBubble(token, attempt, null).andExpect(status().isOk()).andExpect(jsonPath("$.completed.bubble").value(true));
      }
      for (String table : tables) {
        if ("player_achievements".equals(table)) continue;
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id=?",
            Integer.class, learner), table);
      }
      assertEquals(1, jdbc.queryForObject("""
          select count(*) from player_achievements where user_id = ? and achievement_id = 'first'
          """, Integer.class, learner));
      assertEquals(1, jdbc.queryForObject("""
          SELECT count(*) FROM accepted_attempts WHERE user_id=? AND client_attempt_id=? AND valid_moves IS NOT NULL
          """, Integer.class, learner, attempt.toString()));
      assertEquals(1, lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(learner).size());
    } finally {
      transaction.executeWithoutResult(status -> {
        for (String table : tables) jdbc.update("DELETE FROM " + table + " WHERE user_id=?", learner);
        jdbc.update("DELETE FROM learning_attempts WHERE user_id=?", learner);
        jdbc.update("DELETE FROM game_challenges WHERE user_id=?", learner);
        jdbc.update("DELETE FROM audit_events WHERE actor_id=?", learner);
        jdbc.update("DELETE FROM app_users WHERE id=?", learner);
      });
    }
  }

  private void submitConcurrently(String token, UUID mapAttempt, UUID classAttempt, String assignmentId)
      throws Exception {
    var ready = new CountDownLatch(3);
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(3);
    var requests = new ArrayList<Future<?>>();
    try {
      for (UUID attempt : List.of(mapAttempt, mapAttempt, classAttempt)) {
        requests.add(pool.submit(() -> {
          ready.countDown();
          if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start gate timed out");
          submitBubble(token, attempt, attempt.equals(classAttempt) ? assignmentId : null).andExpect(status().isOk());
          return null;
        }));
      }
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      for (var request : requests) request.get(15, TimeUnit.SECONDS);
    } finally {
      start.countDown();
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  private UUID verifiedHardAttempt(String token, String assignmentId) throws Exception {
    var challenge = post("/api/game/me/bubble-challenges").header("Authorization", token);
    if (assignmentId != null) challenge.param("assignmentId", assignmentId);
    var issued = json.readTree(mvc.perform(challenge).andExpect(status().isCreated()).andReturn()
        .getResponse().getContentAsString());
    UUID attemptId = UUID.fromString(issued.path("clientAttemptId").asText());
    var input = new ArrayList<Integer>();
    issued.path("input").forEach(value -> input.add(value.asInt()));
    var trace = new BubbleTrace(input);
    var events = new ArrayList<Map<String, Object>>();
    while (!trace.done()) {
      events.add(move(trace, events.size() + 1, trace.items().get(trace.pair()).getId(), trace.pair() + 1));
    }
    events.add(event(events.size() + 1, "completed", (events.size() + 1) * 100));
    var log = header(input, events);
    log.put("difficulty", issued.path("difficulty").asText("hard"));
    if (assignmentId != null) {
      log.put("source", "classroom");
      log.put("assignmentId", assignmentId);
    }
    upload(token, attemptId, log).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("completed"));
    return attemptId;
  }

  private ResultActions submitBubble(String token, UUID attemptId, String assignmentId)
      throws Exception {
    var body = new LinkedHashMap<String, Object>(Map.of("clientAttemptId", attemptId, "lessonId", "bubble", "stage", 1));
    if (assignmentId != null) body.put("assignmentId", assignmentId);
    return mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsString(body)));
  }

  @Test void preservesWrongDecisionsReplaysAndDeduplicatesPrefixesWithoutFakeMastery() throws Exception {
    String token=register("bubble.logs"); UUID id=UUID.randomUUID();
    var input=List.of(3,1,2); var trace=new BubbleTrace(input); var events=new ArrayList<Map<String,Object>>();
    var h=header(input,events);
    upload(token,id,h).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(0));
    events.add(move(trace,1,2,1)); // Wrong pair, leaves the board intact.
    upload(token,id,h).andExpect(status().isOk());
    events.add(move(trace,2,1,0)); // Retry of the same opportunity.
    events.add(move(trace,3,2,1));
    events.add(event(4,"completed",400));
    for(int i=0;i<2;i++) upload(token,id,h).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(4)).andExpect(jsonPath("$.status").value("completed"));
    // A delayed shorter request can acknowledge, never rewind an accepted tail.
    upload(token,id,header(input,events.subList(0,1))).andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(4));
    var raw=read(token,id,"");
    assertFalse(raw.path("receivedAt").asText().isBlank());
    assertEquals(4,raw.path("events").size());
    assertFalse(raw.path("events").get(0).path("evaluation").path("correct").asBoolean());
    assertEquals(raw.path("events").get(0).path("evaluation").path("before"),raw.path("events").get(0).path("evaluation").path("after"));
    var observations=read(token,id,"/observations");
    assertEquals(3,observations.path("decisions").asInt());
    assertEquals(1,observations.path("retryDecisions").asInt());
    assertEquals(2,observations.path("observations").size());
    assertFalse(observations.path("observations").get(0).path("receivedAt").asText().isBlank());
    assertEquals(0,observations.path("observations").get(0).path("response").asInt());
    assertEquals(1,observations.path("observations").get(1).path("response").asInt());
    assertEquals("not_requested",observations.path("modelStatus").asText());
    assertTrue(observations.path("mastery").isNull());
    assertEquals(0,fixtures.scalar("SELECT COUNT(*) FROM accepted_attempts WHERE practice_event_id IS NOT NULL AND user_id=?",Integer.class,accounts.byEmail("bubble.logs@example.test").id()));
  }
  @Test void rejectsChangedMetadataEventsGapsAndImpossibleCompletionsAtomically() throws Exception {
    String token=register("bubble.invalid"); UUID id=UUID.randomUUID();
    var input=List.of(3,1,2); var trace=new BubbleTrace(input);
    var e=move(trace,1,1,0); var h=header(input,List.of(e));
    upload(token,id,h).andExpect(status().isOk());
    var different=header(List.of(4,1,2),List.of(e));
    upload(token,id,different).andExpect(status().isConflict());
    var changed=new LinkedHashMap<>(e); changed.put("inputMethod","touch");
    upload(token,id,header(input,List.of(changed))).andExpect(status().isConflict());
    var gap=event(3,"completed",300);
    upload(token,id,header(input,List.of(e,gap))).andExpect(status().isBadRequest());
    var falseFinish=event(2,"completed",200);
    upload(token,id,header(input,List.of(e,falseFinish))).andExpect(status().isBadRequest());
    assertEquals(1,read(token,id,"").path("eventCount").asInt());
  }
  @Test void rejectsStateDriftNonDecisionsAndNonPlayModes() throws Exception {
    String token=register("bubble.drift"); var input=List.of(3,1,2);
    var trace=new BubbleTrace(input); var move=move(trace,1,1,0);
    move.put("before",trace.snapshot());
    UUID id=UUID.randomUUID();
    upload(token,id,header(input,List.of(move))).andExpect(status().isBadRequest());
    var self=event(1,"move",100); self.putAll(Map.of("itemId",0,"targetIndex",0,"inputMethod","mouse","before",new BubbleTrace(input).snapshot()));
    upload(token,id,header(input,List.of(self))).andExpect(status().isBadRequest());
    var demo=header(input,List.of()); demo.put("mode","demo");
    upload(token,id,demo).andExpect(status().isBadRequest());
    mvc.perform(get("/api/game/me/learning-attempts/"+id).header("Authorization",token)).andExpect(status().isNotFound());
  }
  @Test void recordsLifecycleAndKeepsAutomaticSortedRunsOutOfObservations() throws Exception {
    String token=register("bubble.lifecycle"); UUID sorted=UUID.randomUUID();
    upload(token,sorted,header(List.of(1,1),List.of(event(1,"completed",0)))).andExpect(status().isOk());
    assertTrue(read(token,sorted,"/observations").path("observations").isEmpty());
    var pause=event(1,"pause",100); pause.put("reason","settings");
    var resume=event(2,"resume",100);
    var end=event(3,"timed_out",300000); end.put("reason","timeout");
    UUID timed=UUID.randomUUID();
    upload(token,timed,header(List.of(2,1),List.of(pause,resume,end))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("timed_out"));
    var wrong=event(2,"move",200); wrong.putAll(Map.of("itemId",1,"targetIndex",0,"inputMethod","touch","before",new BubbleTrace(List.of(2,1)).snapshot()));
    upload(token,UUID.randomUUID(),header(List.of(2,1),List.of(pause,wrong))).andExpect(status().isBadRequest());
  }
  @Test void requiresLearnerAndScopesAllReadsToTheOwner() throws Exception {
    String first=register("bubble.owner"),other=register("bubble.other"); UUID id=UUID.randomUUID();
    upload(first,id,header(List.of(2,1),List.of())).andExpect(status().isOk());
    mvc.perform(get("/api/game/me/learning-attempts/"+id).header("Authorization",other)).andExpect(status().isNotFound());
    mvc.perform(get("/api/game/me/learning-attempts/"+id+"/observations")).andExpect(status().isUnauthorized());
    var classroom=header(List.of(2,1),List.of()); classroom.put("source","classroom"); classroom.put("assignmentId",UUID.randomUUID());
    upload(first,UUID.randomUUID(),classroom).andExpect(status().isNotFound());
  }
}
