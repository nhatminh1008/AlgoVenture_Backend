package edu.algoventure;

import static edu.algoventure.ClassroomJoinCodeTestSupport.issueJoinCode;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassroomOperationsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    @Autowired edu.algoventure.service.ClassroomLifecycle lifecycle;

    private MockHttpSession teacher;
    private String token, classroom, user, quiz, path;

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType("application/json").content(json.writeValueAsString(value));
    }

    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode learn(MockHttpServletRequestBuilder request) throws Exception {
        return read(request.header("Authorization", token));
    }

    private JsonNode instruct(MockHttpServletRequestBuilder request) throws Exception {
        return read(request.session(teacher).with(csrf()));
    }

    private JsonNode start(String device) throws Exception {
        return learn(body(post(path + "/start"), Map.of("deviceId", device)));
    }

    private Map<String, Object> answers(JsonNode session, int revision, String... selected) {
        return Map.of("deviceId", "first", "clientAttemptId", session.path("clientAttemptId").asText(),
                "revision", revision, "answers", List.of(Map.of("questionId", "multi", "selectedOptionIds", List.of(selected))));
    }

    @BeforeEach void deliver() throws Exception {
        teacher = (MockHttpSession) mvc.perform(body(post("/api/auth/login").with(csrf()),
                Map.of("email","instructor@algoventure.edu", "password","Instructor@Test123")))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        classroom = instruct(body(post("/api/instructor/classes"), Map.of("name", "Quiz " + UUID.randomUUID(),
                "description", "", "level", "basic"))).path("id").asText();
        var learner = read(body(post("/api/game/auth/register"), Map.of("email", UUID.randomUUID() + "@example.test",
                "password", "Learner@Test123", "fullName", "Test learner")));
        token = "Bearer " + learner.path("token").asText();
        user = learner.path("userId").asText();
        learn(body(post("/api/learner/classes/join"), Map.of("code", issueJoinCode(mvc, json, teacher, classroom))));
        var options = List.of(Map.of("id","a","text","A"), Map.of("id","b","text","B"), Map.of("id","c","text","C"));
        var multi = Map.of("id","multi","prompt","Choose two","options",options,"correctOptionIds",List.of("a","c"),
                "points",2,"explanation","Hidden text");
        var single = Map.of("id","single","prompt","Choose one","options",options,"correctOptionId","b","points",1);
        var published = instruct(body(post("/api/instructor/quizzes"), Map.of("classId", classroom, "title", "Quiz",
                "description", "", "status", "Published", "due", "2099-01-01", "durationMinutes", 10,
                "questions", List.of(multi,single), "recipientUserIds", List.of(user))));
        assertEquals(10, published.path("durationMinutes").asInt());
        quiz = published.path("id").asText();
        path = "/api/learner/assignments/" + quiz;
    }

    private String room() {return "/api/instructor/classes/"+classroom;}
    private String work(String id) {return "/api/instructor/assignments/"+id;}
    private JsonNode book() throws Exception {return instruct(get(room()+"/gradebook"));}
    private void act(String url,Object data) throws Exception {
        mvc.perform(body(post(url),data).session(teacher).with(csrf())).andExpect(status().is2xxSuccessful());
        em.flush(); em.clear();
    }
    private void reject(String url,Object data) throws Exception {
        mvc.perform(body(post(url),data).session(teacher).with(csrf())).andExpect(status().is4xxClientError());
    }
    private void finish(String id,String action) throws Exception {act(work(id)+"/"+action,Map.of("reason","Kiểm tra"));}
    private void incident(String id, String status, Map<String,List<Integer>> stages) throws Exception {
        act(work(id)+"/incident",Map.of("recipientUserIds",List.of(user),"reason","Kiểm tra sự cố kỹ thuật",
                "status",status,"stages",stages));
    }
    private void confirmIncident(String id, Map<String,List<Integer>> stages) throws Exception {
        incident(id,"VERIFYING",Map.of());
        incident(id,"CONFIRMED",stages);
    }
    private byte[] download() throws Exception {
        return mvc.perform(get(room()+"/export").session(teacher)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    private String deliverGame() throws Exception {
        var config = Map.of("stages", List.of(Map.of("stage",1), Map.of("stage",3)));
        String id = instruct(body(post("/api/instructor/assignments"), Map.of("classId",classroom,
                "title","Bubble 2 "+UUID.randomUUID(),"description","","status","Active","due","2099-02-01",
                "lessonIds",List.of("bubble"), "lessonConfigs",Map.of("bubble",config)))).path("id").asText();
        em.flush();
        em.clear();
        return id;
    }

    private JsonNode historyRow(String work) throws Exception {
        var past = learn(get("/api/learner/class-history"));
        for (var result : past.at("/0/results")) if (work.equals(result.path("id").asText())) return result;
        throw new AssertionError("Missing history for " + work);
    }

    private void depart(String ids, int expected) throws Exception {
        var req = delete("/api/learner/classes/"+classroom).header("Authorization", token);
        if (ids != null) req.header("X-Classroom-Leave-Work", ids);
        mvc.perform(req).andExpect(status().is(expected));
        em.flush();
        em.clear();
    }

    private void returnWithPermission() throws Exception {
        act(room()+"/members/"+user+"/allow-return",Map.of());
        learn(body(post("/api/learner/classes/join"),Map.of("code",issueJoinCode(mvc,json,teacher,classroom))));
        em.flush(); em.clear();
    }

    private static JsonNode rowById(JsonNode rows,String id) {
        for(var row:rows) if(id.equals(row.path("id").asText())) return row;
        throw new AssertionError("Missing row "+id);
    }

    private MockHttpSession administrator() throws Exception {
        return (MockHttpSession) mvc.perform(body(post("/api/auth/login").with(csrf()),
                Map.of("email","admin@algoventure.edu","password","Admin@Test123")))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    @Test void removalOfPartialGameNeverBecomesASubmissionAfterExpiry() throws Exception {
        String game=deliverGame();
        read(issue(game,"A",1));
        stageReceipt(game,"bubble",1,850);
        start("first");
        act(room()+"/members/"+user+"/remove",Map.of("reason","Kỷ luật"));
        assertFalse(historyRow(game).path("completed").asBoolean());
        jdbc.update("update assignments set due=current_date-1 where id=?",game);
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        for (String work : List.of(game,quiz)) {
            var row = historyRow(work);
            assertEquals("REMOVED",row.path("reason").asText());
            assertTrue(row.path("completed").isBoolean());
            assertFalse(row.path("completed").asBoolean());
            assertEquals(0,row.path("score").doubleValue());
            assertTrue(row.path("submittedAt").isNull());
        }
        assertEquals(1, historyRow(game).path("passedStages").asInt());
        assertEquals(2, historyRow(game).path("totalStages").asInt());
        assertTrue(learn(get("/api/learner/game-notifications")).isEmpty());
    }

    @Test void returnAfterExportKeepsTheSnapshotAndDoesNotReopenAnInvestigation() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        finish(quiz,"close");
        incident(quiz,"VERIFYING",Map.of());
        assertFalse(book().path("canExport").asBoolean());
        depart("none",204);
        assertTrue(book().path("canExport").asBoolean());
        act(room()+"/export",Map.of());
        var frozen=download();
        returnWithPermission();
        var row=gameReportRow(quiz);
        assertEquals("RESOLVED",row.path("incidentStatus").asText());
        assertEquals(200.0/3,row.path("score").asDouble(),0.01);
        assertFalse(learn(get(path)).path("canPlay").asBoolean());
        assertTrue(book().path("archiveBlockers").isEmpty());
        reject(work(quiz)+"/replacement",Map.of("reason","QA","recipientUserIds",List.of(user)));
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isNoContent());
        assertArrayEquals(frozen,download());
    }

    @Test void missingEvidenceOfAFormerLearnerDoesNotBlockArchiveAfterExport() throws Exception {
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        em.clear();
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        depart("none",204);
        act(room()+"/export",Map.of());
        returnWithPermission();
        var row=gameReportRow(quiz);
        assertEquals("FINAL_LOSS",row.path("incidentStatus").asText());
        assertEquals("LOST_RESULT",row.path("reason").asText());
        assertEquals(0.0,row.get("score").doubleValue());
        assertFalse(row.path("completed").asBoolean());
        assertTrue(book().path("archiveBlockers").isEmpty());
    }

    @Test void unusedQuizReplacementSurvivesApprovedReturnExactlyOnce() throws Exception {
        var original=start("first");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        var due=learn(get(path)).get("dueAt");
        depart("none",204);
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isNotFound());
        returnWithPermission();
        var restored=learn(get(path));
        assertEquals(due,restored.get("dueAt"));
        assertTrue(restored.path("canPlay").asBoolean());
        assertTrue(gameReportRow(quiz).path("replacement").asBoolean());
        assertFalse(rowById(book().path("works"),quiz).path("canClose").asBoolean());
        var retry=start("first");
        assertNotEquals(original.get("clientAttemptId"),retry.get("clientAttemptId"));
        learn(body(post(path+"/attempts"),answers(retry,1,"a","c")));
        assertFalse(gameReportRow(quiz).path("replacement").asBoolean());
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isConflict());
        finish(quiz,"close");
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
    }

    @Test void aClosedGrantCannotBeRevivedByReturningToClass() throws Exception {
        start("first");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        depart("none",204);
        finish(quiz,"close");
        returnWithPermission();
        assertFalse(gameReportRow(quiz).path("replacement").asBoolean());
        assertFalse(learn(get(path)).path("canPlay").asBoolean());
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isConflict());
    }

    @Test void secondVerifiedIncidentMayReplaceAnUnstartedExpiredGrantButNeverALiveOne() throws Exception {
        var game=deliverGame();
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a")));
        for(String id:List.of(quiz,game)) {
            String table=id.equals(quiz)?"quizzes":"assignments";
            var grant=Map.of("recipientUserIds",List.of(user),"reason","QA");
            confirmIncident(id,Map.of());
            act(work(id)+"/replacement",grant);
            assertTrue(gameReportRow(id).path("replacement").asBoolean());
            confirmIncident(id,Map.of());
            reject(work(id)+"/replacement",grant);
            jdbc.update("update "+table+" set due=current_date-1 where id=?",id);
            em.clear();
            var expired=gameReportRow(id);
            assertEquals("CONFIRMED",expired.path("incidentStatus").asText());
            assertFalse(expired.get("replacement").asBoolean());
            assertFalse(expired.get("canPlay").asBoolean());
            reject(work(id)+"/replacement",grant);
            act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","due","2099-04-01"));
            var renewed=gameReportRow(id);
            assertTrue(renewed.path("replacement").asBoolean());
            assertTrue(renewed.path("canPlay").asBoolean());
            assertEquals("RESOLVED",renewed.path("incidentStatus").asText());
        }
    }

    @Test void leaveConfirmationIsBoundToAllOpenWorkIncludingReplacements() throws Exception {
        var original = start("first");
        learn(body(post(path+"/attempts"),answers(original,1,"a","c")));
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Kỹ thuật"));
        assertFalse(learn(get(path)).path("submitOnLeave").asBoolean());
        start("first");
        var retry=learn(get(path));
        assertTrue(retry.path("completed").asBoolean());
        assertTrue(retry.path("submitOnLeave").asBoolean());
        String game=deliverGame();
        read(issue(game,"A",1));
        stageReceipt(game,"bubble",1,880);
        var pending=learn(get("/api/learner/classes/"+classroom+"/assignments"));
        assertEquals(2, pending.size());
        for(var item:pending) assertTrue(item.path("submitOnLeave").asBoolean());
        depart(null,409);
        depart("none",409);
        depart(quiz,409);
        assertEquals(1,book().path("students").size());
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
        depart(String.join(",",new java.util.TreeSet<>(List.of(quiz,game))),204);
        assertEquals(2,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
        var saved=historyRow(game);
        assertEquals("LEFT_CLASS",saved.path("reason").asText());
        assertEquals(1,saved.path("passedStages").asInt());
        assertEquals(2,saved.path("totalStages").asInt());
        assertEquals(44,saved.path("score").doubleValue());
    }

    @Test void rosterMovesExactlyOnceAndUsesTheCurrentEnrollmentTime() throws Exception {
        var classes=learn(get("/api/learner/classes"));
        var joined=java.time.Instant.parse(classes.at("/0/joinedAt").asText());
        assertEquals(jdbc.queryForObject("select joined_at from enrollments where class_id=? and user_id=?",
                java.sql.Timestamp.class,classroom,user).toInstant(),joined);
        var roster=instruct(get(room()+"/roster"));
        assertEquals(classroom,roster.path("classId").asText());
        assertEquals(user,roster.at("/students/0/userId").asText());
        assertTrue(roster.path("departures").isEmpty());
        depart("none",204);
        roster=instruct(get(room()+"/roster"));
        assertTrue(roster.path("students").isEmpty());
        assertEquals(user,roster.at("/departures/0/userId").asText());
        act(room()+"/members/"+user+"/allow-return",Map.of());
        assertTrue(instruct(get(room()+"/roster")).path("students").isEmpty());
        var rejoined=learn(body(post("/api/learner/classes/join"),Map.of("code",issueJoinCode(mvc,json,teacher,classroom))));
        assertTrue(java.time.Instant.parse(rejoined.path("joinedAt").asText()).isAfter(joined));
        roster=instruct(get(room()+"/roster"));
        assertEquals(1,roster.path("students").size());
        assertTrue(roster.path("departures").isEmpty());
    }

    @Test void removalAuditKeepsAllPunctuationAndTheFullReason() throws Exception {
        var admin=administrator();
        var reason="Số lần = 3, id=123, ghi chú\n" + "lý do ".repeat(155)+"hết";
        act(room()+"/members/"+user+"/remove", Map.of("reason",reason));
        var response=read(get("/api/admin/audit-logs").param("kind","classroom.remove").session(admin));
        var event=response.at("/events/0");
        assertEquals(user,event.path("targetAccountId").asText());
        assertEquals(json.valueToTree(List.of("class="+classroom,"reason="+reason)),event.path("changedFields"));
        mvc.perform(get(room()+"/roster").session(admin)).andExpect(status().isForbidden());
    }

    @Test void lockedIsSeparateFromArchivedAndPreservesEnrollment() throws Exception {
        var admin=administrator();
        var code=issueJoinCode(mvc,json,teacher,classroom);
        String lock="/api/admin/classes/"+classroom+"/lock";
        read(body(put(lock),Map.of("locked",true)).session(admin).with(csrf()));
        em.flush();em.clear();
        var roomView=learn(get("/api/learner/classes")).path(0);
        assertTrue(roomView.hasNonNull("lockedAt"));
        assertFalse(roomView.hasNonNull("archivedAt"));
        assertFalse(learn(get(path)).path("canPlay").asBoolean(true));
        mvc.perform(body(post("/api/learner/classes/join"),Map.of("code",code)).header("Authorization",token))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
        mvc.perform(post(room()+"/join-code").session(teacher).with(csrf()))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLASSROOM_LOCKED"));
        depart("none",409);
        read(body(put(lock),Map.of("locked",false)).session(admin).with(csrf()));
        em.flush();em.clear();
        assertFalse(learn(get("/api/learner/classes")).path(0).hasNonNull("lockedAt"));
        assertTrue(learn(get(path)).path("canPlay").asBoolean());
    }

    @Test void archiveChecklistAndCloseWhileAwayRespectEachDeadline() throws Exception {
        var game=deliverGame();
        assertEquals(2, book().path("archiveBlockers").size());
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Bubble 2")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Quiz")));
        act(work(game)+"/extend",Map.of("recipientUserIds",List.of(user),"due","2099-08-14"));
        depart("none",204);
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        jdbc.update("update assignments set due=current_date-1 where id=?",game);
        assertEquals("NOT_STARTED",historyRow(quiz).path("reason").asText());
        finish(quiz,"close");
        finish(game,"close");
        assertEquals("NOT_STARTED",historyRow(quiz).path("reason").asText());
        assertEquals("CLOSED_WHILE_AWAY",historyRow(game).path("reason").asText());
        assertTrue(historyRow(game).path("submittedAt").isNull());
        assertTrue(book().path("archiveBlockers").isEmpty());
    }

    @Test void recordedQuizIsRecoveredAcrossReadsAndSettlementWithoutRegrading() throws Exception {
        var session=start("first");
        assertEquals(session.get("clientAttemptId"),learn(get(path)).get("quizAttemptId"));
        assertEquals(1,book().at("/works/0/runningAttemptCount").asInt());
        var payload=answers(session,1,"a","c");
        var receipt=learn(body(post(path+"/attempts"),payload));
        em.flush(); em.clear();
        assertEquals(1,jdbc.update("delete from quiz_attempts where quiz_id=?",quiz));
        // These are deliberately not the submitted answers. Never grade the draft again.
        jdbc.update("update quiz_sessions set answers='[]' where quiz_id=?",quiz);
        assertEquals(receipt.get("id"),learn(get(path+"/attempts")).at("/0/id"));
        assertEquals(receipt.get("id"),learn(body(post(path+"/attempts"),payload)).get("id"));
        assertEquals(200.0/3,learn(get(path)).path("score").asDouble(),0.01);
        var enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",
                String.class,classroom,user);
        var history=instruct(get(room()+"/students/"+enrollment+"/quizzes/"+quiz));
        assertEquals(receipt.get("id"),history.at("/attempts/items/0/id"));
        assertEquals(receipt.get("submittedAt"),history.at("/attempts/items/0/submittedAt"));
        finish(quiz,"close");
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
        assertEquals(200.0/3,book().path("quizAverage").asDouble(),0.01);
        assertEquals(1,learn(get(path+"/attempts")).size());
        assertTrue(book().path("canExport").asBoolean());
        finish(quiz,"cancel");
        assertEquals(0,learn(get(path+"/attempts")).at("/0/score").asDouble());
    }

    @Test void missingGradeNeedsDecisionBeforeFinalZeroAndRecoveredScoreDoesNotRewriteTheFile() throws Exception {
        var receipt=learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("delete from quiz_attempts where quiz_id=?",quiz);
        jdbc.update("update quiz_sessions set receipt_id=null,receipt_score=null,receipt_result=null where quiz_id=?",quiz);
        finish(quiz,"close");
        var missing=book().at("/students/0/results/0");
        assertTrue(missing.get("completed").asBoolean());
        assertEquals(Instant.parse(receipt.get("submittedAt").asText()), Instant.parse(missing.path("submittedAt").asText()));
        assertFalse(missing.hasNonNull("score"));
        assertEquals("VERIFYING",missing.get("incidentStatus").asText());
        assertFalse(book().get("canExport").asBoolean());
        assertFalse(book().get("archiveBlockers").isEmpty());
        reject(room()+"/export",Map.of());
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isConflict());
        incident(quiz,"CONFIRMED",Map.of());
        reject(room()+"/export",Map.of());
        incident(quiz,"FINAL_LOSS",Map.of());
        assertEquals("MISSING_SCORE",learn(get(path)).get("reason").asText());
        assertTrue(book().path("canExport").asBoolean());
        act(room()+"/export",Map.of());
        var csv=download();
        assertTrue(new String(csv,java.nio.charset.StandardCharsets.UTF_8).contains("Đã nộp, mất dữ liệu điểm"));
        jdbc.update("""
                insert into quiz_attempts(id,user_id,quiz_id,client_id,submitted_at,score,result)
                select ?,user_id,quiz_id,id,ended_at,67,? from quiz_sessions where quiz_id=?
                """,receipt.get("id").asText(),receipt.toString(),quiz);
        assertEquals(67,book().get("quizAverage").asDouble(),0.01);
        assertEquals(67,learn(get(path)).get("score").asDouble(),0.01);
        assertArrayEquals(csv,download());
    }

    private String settleLostMakeup() throws Exception {
        act(work(quiz)+"/makeup",Map.of("reason","Cần làm bù","due","2099-02-01","recipientUserIds",List.of(user)));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        path="/api/learner/assignments/"+child;
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("""
                update quiz_attempts set result=(result::jsonb || '{"score":0,"scorePercent":0,"earnedPoints":0}'::jsonb)::text,
                score=0 where quiz_id=?
                """,child);
        finish(child,"close");
        assertEquals(child,gameReportRow(quiz).path("verifyingMakeupId").asText());
        reject(room()+"/export",Map.of());
        incident(child,"CONFIRMED",Map.of());
        incident(child,"FINAL_LOSS",Map.of());
        assertEquals("FINAL_LOSS",gameReportRow(child).path("incidentStatus").asText());
        return child;
    }

    @Test void onlyLostMakeupReceiptNeedsOneDecisionForExportAndArchive() throws Exception {
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        em.clear();
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        String child=settleLostMakeup();
        var row=gameReportRow(quiz);
        assertTrue(row.path("completed").asBoolean());
        assertEquals("FINAL_LOSS",row.path("incidentStatus").asText());
        assertEquals("MISSING_SCORE",row.path("reason").asText());
        assertEquals(0,row.path("score").asDouble(-1));
        assertEquals(child,row.path("creditedMakeupId").asText());
        assertEquals(gameReportRow(child).get("submittedAt"),row.get("submittedAt"));
        assertTrue(book().path("archiveBlockers").isEmpty());
        assertEquals(0,learn(get("/api/learner/assignments/"+quiz)).path("score").asDouble(-1));
        act(room()+"/export",Map.of());
        assertTrue(new String(download(),java.nio.charset.StandardCharsets.UTF_8).contains("Đã nộp, mất dữ liệu điểm"));
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isNoContent());
    }

    @Test void lostMakeupDoesNotSettleASeparateMissingOriginalReceipt() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("delete from quiz_attempts where quiz_id=?",quiz);
        jdbc.update("update quiz_sessions set receipt_id=null,receipt_score=null,receipt_result=null where quiz_id=?",quiz);
        finish(quiz,"close");
        incident(quiz,"CONFIRMED",Map.of());
        settleLostMakeup();
        assertEquals("VERIFYING",gameReportRow(quiz).path("incidentStatus").asText());
        reject(room()+"/export",Map.of());
        incident(quiz,"CONFIRMED",Map.of());
        incident(quiz,"FINAL_LOSS",Map.of());
        act(room()+"/export",Map.of());
    }

    @Test void cancelOnlyMakeupReopensAnUnresolvedLossUntilTheOriginalIsSettled() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("delete from quiz_attempts where quiz_id=?",quiz);
        jdbc.update("update quiz_sessions set receipt_id=null,receipt_score=null,receipt_result=null where quiz_id=?",quiz);
        finish(quiz,"close");
        incident(quiz,"CONFIRMED",Map.of());
        act(work(quiz)+"/makeup",Map.of("reason","Cần làm bù","due","2099-02-01","recipientUserIds",List.of(user)));
        var pending=gameReportRow(quiz);
        assertTrue(pending.get("completed").asBoolean());
        assertEquals("MAKEUP_PENDING",pending.path("reason").asText());
        assertFalse(pending.hasNonNull("score"));
        assertFalse(book().hasNonNull("quizAverage"));
        var admin=administrator();
        String lock="/api/admin/classes/"+classroom+"/lock";
        read(body(put(lock),Map.of("locked",true)).session(admin).with(csrf()));
        em.flush();em.clear();
        assertEquals("MAKEUP_PENDING",learn(get(path)).path("reason").asText());
        assertFalse(learn(get(path)).hasNonNull("score"));
        read(body(put(lock),Map.of("locked",false)).session(admin).with(csrf()));
        em.flush();em.clear();
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        path="/api/learner/assignments/"+child;
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        finish(child,"close");
        assertEquals(200.0/3,book().get("quizAverage").asDouble(),0.01);
        assertTrue(book().get("canExport").asBoolean());
        finish(child,"cancel");
        assertEquals("VERIFYING",gameReportRow(quiz).get("incidentStatus").asText());
        assertFalse(gameReportRow(quiz).hasNonNull("score"));
        reject(room()+"/export",Map.of());
        incident(quiz,"CONFIRMED",Map.of());
        incident(quiz,"FINAL_LOSS",Map.of());
        assertTrue(book().get("canExport").asBoolean());
        assertEquals("MISSING_SCORE",gameReportRow(quiz).get("reason").asText());
    }

    @Test void corruptOrUnrelatedQuizDetailsCannotOverrideLegacyNumericGrade() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("update quiz_sessions set receipt_id=null,receipt_score=null,receipt_result=null where quiz_id=?",quiz);
        for(String bad:List.of("{}", "broken", "{\"id\":\"elsewhere\",\"earnedPoints\":0,\"maxPoints\":1}",
                "{\"assignmentId\":\"elsewhere\",\"earnedPoints\":1,\"maxPoints\":1}",
                "{\"earnedPoints\":4,\"maxPoints\":2}")) {
            jdbc.update("update quiz_attempts set result=? where quiz_id=?",bad,quiz);
            em.clear();
            assertEquals(67,book().get("quizAverage").asDouble());
            assertEquals(67,learn(get(path)).get("score").asDouble());
            assertEquals(67,learn(get(path+"/attempts")).at("/0/score").asDouble());
        }
    }

    @Test void noSubmissionProofAndConfirmedLossDoNotInventCompletion() throws Exception {
        jdbc.update("update quizzes set due='2020-01-01' where id=?",quiz);
        em.clear();
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        incident(quiz,"FINAL_LOSS",Map.of());
        var row=learn(get(path));
        assertEquals("LOST_RESULT",row.get("reason").asText());
        assertFalse(row.get("completed").asBoolean());
        assertEquals(0,row.get("score").asDouble());
        act(room()+"/export",Map.of());
        assertTrue(new String(download(),java.nio.charset.StandardCharsets.UTF_8).contains("Mất kết quả, không khôi phục được"));
    }

    @Test void confirmationIsRequiredScopedAndConsumedAndTheOldDraftLosesAccess() throws Exception {
        var old=start("first");
        var grant=Map.of("recipientUserIds",List.of(user),"reason","Xin nâng điểm");
        reject(work(quiz)+"/replacement",grant);
        reject(work(quiz)+"/incident",Map.of("recipientUserIds",List.of(user),"status","CONFIRMED","reason","Skip"));
        incident(quiz,"VERIFYING",Map.of());
        reject(work(quiz)+"/replacement",grant);
        incident(quiz,"CONFIRMED",Map.of());
        act(work(quiz)+"/replacement",grant);
        reject(work(quiz)+"/replacement",grant);
        assertFalse(learn(get(path)).hasNonNull("quizAttemptId"));
        assertEquals("RESOLVED",book().at("/students/0/results/0/incidentStatus").asText());
        reject(work(quiz)+"/close",Map.of("reason","Still entitled"));
        var fresh=start("first");
        assertNotEquals(old.get("clientAttemptId"),fresh.get("clientAttemptId"));
        mvc.perform(body(post(path+"/attempts"),answers(old,1,"a","c")).header("Authorization",token))
                .andExpect(status().isConflict());
        learn(body(post(path+"/attempts"),answers(fresh,1,"a","c")));
        reject(work(quiz)+"/replacement",grant);
        finish(quiz,"close");
    }

    @Test void longTitleAndLinkedMakeupAreSafeForAllRecipientRoutes() throws Exception {
        String title="Q".repeat(100);
        jdbc.update("update quizzes set title=? where id=?",title,quiz);
        em.clear();
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a")));
        finish(quiz,"close");
        var grant=Map.of("reason","Sự cố đã xác nhận","due","2099-02-01","recipientUserIds",List.of(user));
        reject(work(quiz)+"/makeup",grant);
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/makeup",grant);
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        var item=learn(get("/api/learner/assignments/"+child));
        assertEquals(quiz,item.get("parentId").asText());
        assertEquals(title,item.get("parentTitle").asText());
        assertTrue(item.get("title").asText().length()<=100);
        assertTrue(book().path("works").findValuesAsText("makeupReason").contains("Sự cố đã xác nhận"));
        var outsider=read(body(post("/api/game/auth/register"),Map.of("email",UUID.randomUUID()+"@example.test",
                "password","Learner@Test123","fullName","Late learner")));
        read(body(post("/api/learner/classes/join"),Map.of("code",issueJoinCode(mvc,json,teacher,classroom)))
                .header("Authorization","Bearer "+outsider.get("token").asText()));
        var add=Map.of("recipientUserIds",List.of(outsider.get("userId").asText()));
        reject(work(child)+"/recipients",add);
        reject(room()+"/quizzes/"+child+"/recipients",add);
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_recipients where quiz_id=?",Integer.class,child));
    }

    @Test void publishedPaperCannotBeReusedAsMakeupWithNewIdsAndShuffledContent() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a")));
        finish(quiz,"close");
        for(boolean published:List.of(true,false))
            instruct(body(put("/api/instructor/quizzes/"+quiz+"/answers"),Map.of("published",published)));
        confirmIncident(quiz,Map.of());
        var options=List.of(Map.of("id","z","text","C"),Map.of("id","x","text","A"),Map.of("id","y","text","B"));
        int i=0;
        for(String prompt:List.of("CHOOSE   ONE","A new task")) {
            var questions=List.of(Map.of("id","new1","prompt",prompt,"options",options,"correctOptionId","y","points",1),
                    Map.of("id","new2","prompt","Choose two","options",options,"correctOptionIds",List.of("z","x"),"points",2));
            var template=instruct(body(post("/api/instructor/quiz-templates"),Map.of("title","Alternate "+i,"description","","questions",questions)));
            var request=Map.of("reason","Validated","due","2099-02-01","recipientUserIds",List.of(user),
                    "quizTemplateId",template.get("id").asText());
            if(i++==0) reject(work(quiz)+"/makeup",request);
            else act(work(quiz)+"/makeup",request);
        }
    }

    @Test void linkedScoresAndSingleExportSurviveCancellation() throws Exception {
        reject(room()+"/export",Map.of());
        reject(work(quiz)+"/close",Map.of("reason","Too early"));
        var first=start("first");
        var original=learn(body(post(path+"/attempts"),answers(first,1,"a")));
        assertEquals("NO_CORRECT_ANSWER",book().at("/students/0/results/0/reason").asText());
        reject(work(quiz)+"/close",Map.of("reason","  "));
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/makeup",Map.of("reason","Lỗi hệ thống","due","2099-02-01","recipientUserIds",List.of(user)));
        String other=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        path="/api/learner/assignments/"+other;
        var second=start("first");
        learn(body(post(path+"/attempts"),answers(second,1,"a","c")));
        finish(other,"close");
        assertEquals(200.0/3,book().path("quizAverage").asDouble(),0.01);
        var enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",
                String.class,classroom,user);
        var history=instruct(get(room()+"/students/"+enrollment+"/quizzes/"+quiz));
        assertEquals(original.get("submittedAt"),history.at("/quiz/statistics/latestSubmittedAt"));
        assertEquals(original.get("id"),history.at("/attempts/items/0/id"));
        assertEquals(other,history.at("/quiz/creditedMakeupId").asText());
        assertEquals(gameReportRow(other).get("dueAt"),gameReportRow(quiz).get("creditedMakeupDueAt"));
        act(room()+"/export",Map.of());
        byte[] csv=download();
        var text=new String(csv,java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(text.contains("Điểm và giờ nộp từ đợt bù #"+other));
        assertTrue(text.contains("Hạn đợt bù 2099-02-02T00:00+07:00"));
        assertTrue(csv.length>20);
        finish(other,"cancel");
        assertEquals(0.0,book().path("quizAverage").doubleValue());
        assertFalse(gameReportRow(quiz).hasNonNull("creditedMakeupId"));
        act(room()+"/export",Map.of());
        assertArrayEquals(csv,download());
        finish(quiz,"cancel");
        assertTrue(book().path("quizAverage").isNull());
        assertArrayEquals(csv,download());
        assertEquals(1,jdbc.queryForObject("select count(*) from classroom_exports where class_id=?",Integer.class,classroom));
    }

    @Test void voluntaryLeaveSubmitsButRemovalDoesNotAndPermanentlyBlocksReentry() throws Exception {
        var first=start("first");
        learn(body(put(path+"/draft"),answers(first,1,"a","c")));
        mvc.perform(delete("/api/learner/classes/"+classroom).header("Authorization",token).header("X-Classroom-Leave-Work",quiz)).andExpect(status().is2xxSuccessful());
        em.flush(); em.clear();
        assertTrue(book().path("students").isEmpty());
        var history=learn(get("/api/learner/class-history"));
        assertEquals(200.0/3,history.at("/0/results/0/score").asDouble(),0.01);
        assertFalse(history.toString().contains("correctOptionIds"));
        String code=issueJoinCode(mvc,json,teacher,classroom);
        mvc.perform(body(post("/api/learner/classes/join"),Map.of("code",code)).header("Authorization",token))
                .andExpect(status().is4xxClientError());
        String member=room()+"/members/"+user+"/";
        act(member+"allow-return",Map.of());
        learn(body(post("/api/learner/classes/join"),Map.of("code",code)));
        em.flush(); em.clear();
        assertEquals(200.0/3,book().path("quizAverage").asDouble(),0.01);
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("reason","Gián đoạn","recipientUserIds",List.of(user)));
        start("first");
        reject(member+"remove",Map.of());
        act(member+"remove",Map.of("reason","Vi phạm"));
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=? and user_id=?",Integer.class,quiz,user));
        assertTrue(instruct(get(room()+"/departures")).path(0).path("removed").asBoolean());
        history=learn(get("/api/learner/class-history"));
        assertEquals("REMOVED",history.at("/0/results/0/reason").asText());
        assertEquals(0,history.at("/0/results/0/score").doubleValue());
        reject(member+"allow-return",Map.of());
        mvc.perform(body(post("/api/learner/classes/join"),Map.of("code",code)).header("Authorization",token))
                .andExpect(status().is4xxClientError());
        assertTrue(book().path("students").isEmpty());
    }

    private MockHttpServletRequestBuilder issue(String id,String device,int stage) {
        return post("/api/game/me/bubble-challenges").param("assignmentId",id)
            .header("X-Classroom-Stage",stage).header("X-Classroom-Device",device).header("Authorization",token);
    }

    @Test void aReplacementOnlyInvalidatesItsOwnCellAndEndsWhenThatCellHasANewReceipt() throws Exception {
        var game=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Other cells",
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble","graph-basics"))));
        String id=game.get("id").asText();
        em.flush(); em.clear();
        var bubble=issue(id,"A",1).param("clientRequestId",UUID.randomUUID().toString());
        var first=read(bubble);
        var graph=post("/api/game/me/graph-challenges").header("Authorization",token)
                .param("lessonId","graph-basics").param("client","web").param("level","0")
                .param("assignmentId",id).header("X-Classroom-Device","A");
        var oldBoard=read(graph);
        var actions=List.of(0,2,5,9).stream().map(n->Map.of("action","build","index",n)).toList();
        var proof=new LinkedHashMap<String,Object>(Map.of("lessonId","graph-basics","assignmentId",id,
                "stage",1,"actions",actions,"clientAttemptId",oldBoard.get("clientAttemptId").asText()));
        confirmIncident(id,Map.of("graph-basics",List.of(1)));
        reject(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Mở sai chặng",
                "stages",Map.of("bubble",List.of(1))));
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Sự cố kỹ thuật",
                "stages",Map.of("graph-basics",List.of(1))));
        assertEquals(2,learn(get("/api/learner/assignments/"+id)).get("lessonIds").size());
        assertEquals(first.get("clientAttemptId"),read(bubble).get("clientAttemptId"));
        var poll=get("/api/game/me/assignment-lesson-access").param("assignmentId",id)
                .param("lessonId","graph-basics").param("stage","1").param("timing","true")
                .param("clientAttemptId",oldBoard.path("clientAttemptId").asText())
                .header("X-Classroom-Device","A").header("Authorization",token);
        mvc.perform(poll).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHALLENGE_UNAVAILABLE"));
        var timing=learn(get("/api/game/me/assignment-lesson-access").param("assignmentId",id)
                .param("lessonId","bubble").param("stage","1").param("timing","true")
                .param("clientAttemptId",first.path("clientAttemptId").asText()).header("X-Classroom-Device","A"));
        assertTrue(timing.hasNonNull("elapsedSinceIssueMs"));
        mvc.perform(body(post("/api/game/me/completions"),proof).header("Authorization",token).header("X-Classroom-Device","A"))
                .andExpect(status().is4xxClientError());
        var fresh=read(graph);
        proof.put("clientAttemptId",fresh.get("clientAttemptId").asText());
        learn(body(post("/api/game/me/completions"),proof).header("X-Classroom-Device","A"));
        assertFalse(jdbc.queryForObject("select replacement from classroom_rights where work_id=? and user_id=?",
                Boolean.class,id,user));
        assertEquals(first.get("clientAttemptId"),read(bubble).get("clientAttemptId"));

        // The Graph grant never superseded the older Bubble board. A scene change
        // must detect that board just as issuance and completion do.
        jdbc.update("""
            update accepted_attempts set valid_moves=4,verified_errors=0,stars=3,score=900,time_score=900
            where assignment_id=? and lesson_id='graph-basics'
            """,id);
        em.clear();
        var before=gameReportRow(id);
        assertEquals("RESOLVED",before.path("incidentStatus").asText());
        var admin=administrator();
        updateScene(admin,"Draft",1,true);
        updateScene(admin,"Draft",2,false);
        updateScene(admin,"Published",2,true);
        var after=gameReportRow(id);
        assertEquals("VERIFYING",after.path("incidentStatus").asText());
        assertEquals(json.valueToTree(Map.of("bubble",List.of(1))),after.path("incidentStages"));
        assertEquals(before.get("dueAt"),after.get("dueAt"));
        assertEquals(90,after.at("/best/graph-basics/1").asInt());
        mvc.perform(bubble.header("X-Classroom-Scene-Version","2")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHALLENGE_VERSION_CHANGED"));
        assertEquals(2,learn(get("/api/learner/assignments/"+id)).get("lessonIds").size());
    }

    @Test void scopedReplacementAfterDeadlineDoesNotReopenUnrelatedStages() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,800);
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        var before=learn(get("/api/learner/assignments/"+id));
        assertTrue(before.path("completed").asBoolean());
        assertEquals(40,before.path("score").asInt());
        var submitted=gameReportRow(id).get("submittedAt");
        assertNotNull(submitted);
        confirmIncident(id,Map.of("bubble",List.of(3)));
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Sự cố kỹ thuật",
                "due","2099-03-01","stages",Map.of("bubble",List.of(3))));
        var after=learn(get("/api/learner/assignments/"+id));
        assertTrue(after.path("completed").asBoolean());
        assertTrue(after.path("canPlay").asBoolean());
        assertEquals(40,after.path("score").asInt());
        var grade=gameReportRow(id);
        assertEquals(40,grade.path("score").asInt());
        assertEquals(submitted,grade.get("submittedAt"));
        var stages=after.at("/lessonConfigs/bubble/stages");
        assertEquals(1,stages.size());
        assertEquals(3,stages.get(0).get("stage").asInt());
        assertEquals("[1,3]",after.at("/assignedStages/bubble").toString());
        assertEquals("[1]",after.at("/linkedLevels/bubble").toString());
        mvc.perform(issue(id,"A",1)).andExpect(status().is4xxClientError());
        read(issue(id,"A",3));
        stageReceipt(id,"bubble",3,900);
        assertEquals(85,learn(get("/api/learner/assignments/"+id)).path("score").asInt());
        assertEquals(submitted,gameReportRow(id).get("submittedAt"));
    }

    private JsonNode gameReportRow(String id) throws Exception {
        for(var row:book().at("/students/0/results")) if(id.equals(row.path("id").asText())) return row;
        throw new AssertionError("Missing game "+id);
    }

    @Test void makeupRespectsOriginalOrderAndNeverAddsAnUnassignedDifficulty() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        finish(id,"close");
        incident(id,"VERIFYING",Map.of());
        reject(work(id)+"/incident",Map.of("recipientUserIds",List.of(user),"reason","QA","status","CONFIRMED",
                "stages",Map.of("bubble",List.of(3))));
        var both=Map.of("bubble",List.of(1,3));
        incident(id,"CONFIRMED",both);
        act(work(id)+"/makeup",Map.of("recipientUserIds",List.of(user),"reason","Lỗi hệ thống",
                "due","2099-03-01","stages",both));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,id);
        assertEquals(3,learn(get("/api/learner/assignments/"+child)).at("/lockedStages/bubble/0").asInt());
        mvc.perform(issue(child,"A",3)).andExpect(status().isConflict());
        read(issue(child,"A",1));
        stageReceipt(child,"bubble",1,900);
        mvc.perform(issue(child,"A",2)).andExpect(status().is4xxClientError());
        read(issue(child,"A",3));
        stageReceipt(child,"bubble",3,700);
        assertEquals(80,gameReportRow(id).path("score").asInt());
    }

    @Test void onlyHardByDesignHasNoUnassignedPrerequisite() throws Exception {
        var game=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Hard only",
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble"),
                "lessonConfigs",Map.of("bubble",Map.of("stages",List.of(Map.of("stage",3)))))));
        String id=game.get("id").asText();
        em.flush(); em.clear();
        read(issue(id,"A",3));
    }

    @Test void recoveryCannotSkipFailedOriginalStageEvenForLegacyScopedRights() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        incident(id,"VERIFYING",Map.of());
        reject(work(id)+"/incident",Map.of("recipientUserIds",List.of(user),"reason","QA","status","CONFIRMED",
                "stages",Map.of("bubble",List.of(3))));
        jdbc.update("update classroom_rights set stage_scope='{\"bubble\":[3]}' where work_id=? and user_id=?",id,user);
        assertEquals(3,learn(get("/api/learner/assignments/"+id)).at("/lockedStages/bubble/0").asInt());
        mvc.perform(issue(id,"A",3)).andExpect(status().isConflict());
        stageReceipt(id,"bubble",1,800);
        read(issue(id,"A",3));
    }

    @Test void staleSelectionWritesCannotSettleTheBubbleReplacementOnAnotherDevice() throws Exception {
        var game=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Reopen one",
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble","selection"))));
        String id=game.get("id").asText();
        em.flush(); em.clear();
        var selection=learn(post("/api/game/me/sort-challenges").param("assignmentId",id)
                .param("lessonId","selection").header("X-Classroom-Device","A"));
        String old=selection.get("clientAttemptId").asText();
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        confirmIncident(id,Map.of("bubble",List.of(1)));
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Sự cố kỹ thuật",
                "due","2099-03-01","stages",Map.of("bubble",List.of(1))));
        var bubble=issue(id,"B",1).param("clientRequestId",UUID.randomUUID().toString());
        var fresh=read(bubble);

        var submission=Map.of("clientAttemptId",old,"lessonId","selection","stage",1,"assignmentId",id);
        mvc.perform(body(post("/api/game/me/completions"),submission)
                .header("Authorization",token).header("X-Classroom-Device","A")).andExpect(status().isConflict());
        var event=Map.of("eventId",UUID.randomUUID(),"sequence",1,"kind","started",
                "elapsedMs",1,"occurredAt","2026-01-01T10:00:01Z");
        var log=Map.of("schemaVersion",1,"engineVersion","gameplay-v1","lessonId","selection","mode","play",
                "source","classroom","assignmentId",id,"difficulty",selection.get("difficulty").asText(),
                "stage",1,"startedAt","2026-01-01T10:00:00Z","events",List.of(event));
        for(String device:List.of("A","B")) {
            mvc.perform(body(put("/api/game/me/learning-attempts/{id}",old).param("format","gameplay-v1"),log)
                    .header("Authorization",token).header("X-Classroom-Device",device)).andExpect(status().isConflict());
        }
        assertEquals(fresh.get("clientAttemptId"),read(bubble).get("clientAttemptId"));
        assertTrue(jdbc.queryForObject("""
            select replacement and finished_at is null and device_id='B'
            from classroom_rights where work_id=? and user_id=?
            """,Boolean.class,id,user));
    }

    @Test void gameAllowsReplayButNotSkippingSelectedStagesOrChangingDevice() throws Exception {
        var config=Map.of("stages",List.of(Map.of("stage",1,"timeLimitSeconds",120),Map.of("stage",3,"timeLimitSeconds",300)));
        var game=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Stages",
            "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble"),
            "lessonConfigs",Map.of("bubble",config))));
        String id=game.path("id").asText();
        em.flush(); em.clear();
        mvc.perform(issue(id,"A",3)).andExpect(status().is4xxClientError());
        var first=read(issue(id,"A",1));
        assertEquals(120,first.path("timeLimitSeconds").asInt());
        assertNotEquals(first,read(issue(id,"A",1)));
        mvc.perform(issue(id,"B",1)).andExpect(status().is4xxClientError());
        var summary=learn(get("/api/learner/assignments/"+id));
        assertTrue(summary.path("completed").asBoolean());
        assertFalse(summary.path("canPlay").asBoolean());
        assertEquals("DEVICE_CHANGED",summary.path("reason").asText());
        finish(id,"close");
    }

    @Test void blankManualSubmissionIsCompletedWithOneNoticeAndExplicitZero() throws Exception {
        var session=start("first");
        var blank=answers(session,1);
        var receipt=learn(body(post(path+"/attempts"),blank));
        assertEquals(receipt,learn(body(post(path+"/attempts"),blank)));
        var row=book().at("/students/0/results/0");
        assertTrue(row.path("completed").asBoolean());
        assertEquals(0.0,row.path("score").doubleValue());
        assertEquals("BLANK_PAPER",row.path("reason").asText());
        assertEquals("SUBMITTED",receipt.path("reason").asText());
        var notices=learn(get("/api/learner/game-notifications"));
        assertEquals(1,notices.size());
        assertEquals("QUIZ_COMPLETED",notices.path(0).path("kind").asText());
        mvc.perform(post("/api/learner/game-notifications/"+notices.at("/0/id").asText()+"/read")
                .header("Authorization",token)).andExpect(status().isNoContent());
        finish(quiz,"close");
        var latest=learn(get("/api/learner/game-notifications"));
        assertFalse(latest.at("/0/read").asBoolean(true));
        assertTrue(latest.at("/1/read").asBoolean(false));
        act(room()+"/export",Map.of());
        assertTrue(new String(download(),java.nio.charset.StandardCharsets.UTF_8).contains("Nộp trắng"));
    }

    @Test void untouchedZeroOnlyAfterDeadlineAndExtensionRestoresBlank() throws Exception {
        assertTrue(book().path("quizAverage").isNull());
        jdbc.update("update quizzes set due='2020-01-01' where id=?",quiz);
        em.clear();
        assertEquals(0.0,book().path("quizAverage").doubleValue());
        act(work(quiz)+"/extend",Map.of("due","2099-04-01","recipientUserIds",List.of(user)));
        assertTrue(book().path("quizAverage").isNull());
        assertTrue(learn(get(path)).path("canPlay").asBoolean());
        jdbc.update("update classroom_rights set deadline=clock_timestamp()-interval '1 day' where work_id=?",quiz);
        finish(quiz,"close");
        assertEquals("NOT_STARTED",gameReportRow(quiz).path("reason").asText());
        act(room()+"/export",Map.of());
        String csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("Quá hạn chưa làm"));
        assertFalse(csv.contains("CLOSED"));
    }

    @Test void anAwardWithOneLostStageRetainsCompletionAndBlocksExportUntilTheLossIsSettled() throws Exception {
        finish(quiz,"cancel");
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,900);
        stageReceipt(id,"bubble",3,800);
        jdbc.update("""
            insert into completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,progress_recorded)
            select ?,user_id,lesson_id,1,assignment_id,completed_at,true,false from accepted_attempts
            where assignment_id=? and stage=3
            """,UUID.randomUUID().toString(),id);
        var original=gameReportRow(id);
        assertEquals(85,original.path("score").asInt());
        jdbc.update("delete from accepted_attempts where assignment_id=? and stage=3",id);
        var lost=gameReportRow(id);
        assertTrue(lost.path("completed").asBoolean());
        assertEquals(original.get("submittedAt"),lost.get("submittedAt"));
        assertEquals("VERIFYING",lost.path("incidentStatus").asText());
        assertTrue(lost.path("missingScore").asBoolean());
        assertFalse(lost.hasNonNull("score"));
        assertEquals(90,lost.at("/best/bubble/1").asInt());
        assertEquals("[1,3]",lost.at("/passed/bubble").toString());
        finish(id,"close");
        reject(room()+"/export",Map.of());
        incident(id,"CONFIRMED",Map.of("bubble",List.of(3)));
        reject(room()+"/export",Map.of());
        incident(id,"FINAL_LOSS",Map.of());
        assertEquals(45,gameReportRow(id).path("score").asInt());
        act(room()+"/export",Map.of());
        String csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("Còn điểm hợp lệ của 1 chặng"));
        assertTrue(csv.contains("Tiến độ thuật toán"));
        assertTrue(csv.contains("\"2/2\",\"1/1\",\"Đã đóng\",\"1/1\""));
    }

    @Test void quizScoreTimeAndMethodBelongToTheSameReceiptAfterAWeakerRetry() throws Exception {
        var first=learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","Sự cố"));
        start("first");
        assertEquals("DEVICE_CHANGED",start("second").at("/submission/reason").asText());
        var winner=gameReportRow(quiz);
        assertEquals(200.0/3,winner.get("score").asDouble(),0.00001);
        assertEquals("SUBMITTED",winner.get("reason").asText());
        assertFalse(winner.hasNonNull("quizOutcome"));
        var time=Instant.parse(first.get("submittedAt").asText());
        assertEquals(time,Instant.parse(winner.get("submittedAt").asText()));
        finish(quiz,"close");
        act(room()+"/export",Map.of());
        String csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains(time.atOffset(java.time.ZoneOffset.ofHours(7)).toString()));
        assertTrue(csv.contains("66.67"));
    }

    @Test void automaticZeroPreservesDeviceChangeAndBlankPaper() throws Exception {
        start("first"); start("second");
        var result=gameReportRow(quiz);
        assertEquals("BLANK_PAPER",result.path("quizOutcome").asText());
        assertEquals("DEVICE_CHANGED",result.path("reason").asText());
        assertEquals("BLANK_PAPER",learn(get(path)).path("quizOutcome").asText());
        finish(quiz,"close");act(room()+"/export",Map.of());
        assertTrue(new String(download(),java.nio.charset.StandardCharsets.UTF_8).contains("Tự nộp do đổi thiết bị · Nộp trắng"));
    }

    @Test void automaticZeroDistinguishesWrongSelectionsFromNoSelections() throws Exception {
        learn(body(put(path+"/draft"),answers(start("first"),1,"b")));
        start("second");
        assertEquals("NO_CORRECT_ANSWER",gameReportRow(quiz).path("quizOutcome").asText());
    }

    @Test void noCountableWorkExportsADashInsteadOfZeroOverZero() throws Exception {
        finish(quiz,"cancel");act(room()+"/export",Map.of());
        String csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(csv.contains("0/0"));
        assertTrue(csv.contains("\"—\""));
    }
    private void stageReceipt(String workId,String lesson,int stage,int points) {
        jdbc.update("""
            insert into accepted_attempts(user_id,client_attempt_id,lesson_id,stage,assignment_id,receipt_recorded,
                  completed_at,provenance,valid_moves,verified_errors,stars,score,time_score)
            values (?,?,?,?,?,true,clock_timestamp(),'receipt',5,0,3,?,?)
            """,user,UUID.randomUUID().toString(),lesson,stage,workId,points,points);
    }

    @Test void bestOfEachStageThenEqualWeightPerAlgorithmAndScopedMakeup() throws Exception {
        var config=Map.of("stages",List.of(Map.of("stage",1,"timeLimitSeconds",120),Map.of("stage",3)));
        var games=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Weight",
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble","selection"),
                "lessonConfigs",Map.of("bubble",config))));
        String id=games.path("id").asText();
        em.flush(); em.clear();
        stageReceipt(id,"bubble",1,880);
        stageReceipt(id,"bubble",1,700);
        stageReceipt(id,"selection",1,600);
        var current=learn(get("/api/learner/assignments/"+id));
        assertEquals(88,current.at("/stageScores/bubble/1").doubleValue());
        assertFalse(current.path("completed").asBoolean());
        assertTrue(book().path("practiceAverage").isNull());
        var last=read(issue(id,"A",3));
        assertEquals("hard",last.path("difficulty").asText());
        assertEquals(300,last.path("timeLimitSeconds").asInt());
        stageReceipt(id,"bubble",3,520);
        assertEquals(65,book().path("practiceAverage").doubleValue());
        var completedAt=gameReportRow(id).get("submittedAt");
        finish(id,"close");
        confirmIncident(id,Map.of("bubble",List.of(3)));
        act(work(id)+"/makeup",Map.of("reason","Lỗi màn chơi","due","2099-03-01",
                "recipientUserIds",List.of(user),"stages",Map.of("bubble",List.of(3))));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,id);
        var extra=learn(get("/api/learner/assignments/"+child));
        assertEquals(1, extra.path("lessonIds").size());
        assertEquals(3, extra.at("/lessonConfigs/bubble/stages/0/stage").asInt());
        var ins=instruct(get("/api/instructor/state")).path("assignments");
        var adm=read(get("/api/admin/classes/"+classroom+"/challenge-sets").session(administrator()));
        for(var list:List.of(ins,adm)) {
            var copy=rowById(list,child);
            assertEquals(extra.get("lessonIds"),copy.get("lessonIds"));
            assertEquals(extra.get("lessonConfigs"),copy.get("lessonConfigs"));
            assertEquals("hard",copy.at("/lessonConfigs/bubble/difficulty").asText());
            assertEquals(300,copy.at("/lessonConfigs/bubble/timeLimitSeconds").asInt());
            assertEquals(1,copy.at("/lessonConfigs/bubble/stages").size());
            assertFalse(copy.path("lessonConfigs").has("selection"));
            assertEquals(2,rowById(list,id).path("lessonIds").size());
            assertEquals(2,rowById(list,id).at("/lessonConfigs/bubble/stages").size());
        }
        String teacherToken=bearer("instructor");
        String preview="/api/game/instructor-preview";
        var previewList=read(get(preview+"/classes/"+classroom+"/assignments").header("Authorization",teacherToken));
        var previewChild=rowById(previewList,child);
        assertEquals(extra.get("lessonIds"),previewChild.get("lessonIds"));
        assertEquals(id,previewChild.path("parentId").asText());
        assertEquals("Active",previewChild.path("status").asText());
        assertEquals("Closed",rowById(previewList,id).path("status").asText());
        for(String work:List.of(id,child)) {
            var shown=read(get(preview+"/assignments/"+work).param("lessonId","bubble").param("stage","3")
                    .header("Authorization",teacherToken)).get("assignment");
            assertEquals("hard",shown.at("/lessonConfigs/bubble/difficulty").asText());
            assertEquals(300,shown.at("/lessonConfigs/bubble/timeLimitSeconds").asInt());
            assertEquals(work.equals(id)?2:1,shown.at("/lessonConfigs/bubble/stages").size());
            assertEquals(rowById(previewList,work).path("assignedStages"),shown.path("assignedStages"));
        }
        mvc.perform(get(preview+"/assignments/"+child).param("lessonId","bubble").param("stage","1")
                .header("Authorization",teacherToken)).andExpect(status().isBadRequest());
        mvc.perform(get(preview+"/assignments/"+child).param("lessonId","selection").param("stage","1")
                .header("Authorization",teacherToken)).andExpect(status().isBadRequest());
        mvc.perform(issue(child,"A",1)).andExpect(status().is4xxClientError());
        read(issue(child,"A",3));
        stageReceipt(child,"bubble",3,920);
        assertEquals(75,book().path("practiceAverage").doubleValue());
        assertEquals(completedAt,gameReportRow(id).get("submittedAt"));
        assertEquals("[3]",extra.at("/assignedStages/bubble").toString());
        assertFalse(extra.path("assignedStages").has("selection"));
        String enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",
                String.class,classroom,user);
        String detail=room()+"/students/"+enrollment+"/assignments/";
        var makeup=instruct(get(detail+child));
        assertEquals(1,makeup.get("items").size());
        assertEquals("bubble",makeup.at("/items/0/lessonId").asText());
        assertEquals(3,makeup.at("/items/0/stages/0/stage").asInt());
        assertEquals(92,makeup.at("/items/0/score").asDouble());
        assertEquals(1,makeup.at("/items/0/configuration/stages").size());
        var parent=instruct(get(detail+id));
        assertEquals(90,parent.at("/items/0/score").asDouble());
        assertEquals(75,parent.at("/assignment/officialScore").asDouble());
        finish(child,"cancel");
        assertEquals(65,book().path("practiceAverage").doubleValue());
    }

    @Test void anExpiredQuizAndPartialGameDoNotRequireALeaveConfirmationBeforeTheSweep() throws Exception {
        String game=deliverGame();
        read(issue(game,"A",1));
        stageReceipt(game,"bubble",1,800);
        start("first");
        jdbc.update("update quiz_sessions set started_at=clock_timestamp()-interval '11 minutes' where quiz_id=?", quiz);
        jdbc.update("update assignments set due='2020-01-01' where id=?",game);
        em.clear();
        assertFalse(learn(get(path)).path("submitOnLeave").asBoolean(true));
        assertFalse(learn(get("/api/learner/assignments/"+game)).path("submitOnLeave").asBoolean(true));
        assertEquals("2020-01-01T17:00:00Z",gameRow(game).path("submittedAt").asText());
        depart("none",204);
        assertEquals("TIMEOUT",historyRow(quiz).path("reason").asText());
        assertEquals("2020-01-01T17:00:00Z",historyRow(game).path("submittedAt").asText());
    }

    @Test void firstCompletionTimeIsIndependentOfTheBestScoreAtEachStage() throws Exception {
        String game = deliverGame();
        stageReceipt(game,"bubble",1,800);
        stageReceipt(game,"bubble",3,900);
        var initial = gameRow(game);
        assertEquals(85,initial.path("score").asInt());
        assertTrue(initial.hasNonNull("submittedAt"));
        stageReceipt(game,"bubble",1,700);
        assertEquals(initial.path("submittedAt"),gameRow(game).path("submittedAt"));
        stageReceipt(game,"bubble",1,1000);
        assertEquals(95,gameRow(game).path("score").asInt());
        assertEquals(initial.path("submittedAt"),gameRow(game).path("submittedAt"));
    }

    private JsonNode gameRow(String id) throws Exception {
        for (var row : book().at("/students/0/results")) if (id.equals(row.path("id").asText())) return row;
        throw new AssertionError("No gradebook row for " + id);
    }

    @Test void lostStageOnlyInMakeupDoesNotCreateASecondIncidentOnTheParent() throws Exception {
        finish(quiz,"cancel");
        String id=closedOriginal();
        String child=addMakeup(id,1);
        read(issue(child,"A",1));
        stageReceipt(child,"bubble",1,900);
        jdbc.update("""
            insert into completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,progress_recorded)
            select ?,user_id,lesson_id,1,assignment_id,completed_at,true,false from accepted_attempts
            where assignment_id=? and stage=1
            """,UUID.randomUUID().toString(),child);
        jdbc.update("delete from accepted_attempts where assignment_id=?",child);
        finish(child,"close");
        assertEquals(child,gameReportRow(id).path("verifyingMakeupId").asText());
        reject(room()+"/export",Map.of());
        incident(child,"CONFIRMED",Map.of("bubble",List.of(1)));
        incident(child,"FINAL_LOSS",Map.of());
        var row=gameReportRow(id);
        assertTrue(row.path("completed").asBoolean());
        assertEquals("FINAL_LOSS",row.path("incidentStatus").asText());
        assertEquals("MISSING_SCORE",row.path("reason").asText());
        assertEquals(0,row.path("score").asDouble(-1));
        act(room()+"/export",Map.of());
    }

    private int openForMaintenance(MockHttpSession admin, String lesson) throws Exception {
        var list=read(get("/api/admin/algorithms").session(admin));
        return rowById(list,lesson).path("openAssignmentCount").asInt(-1);
    }

    @Test void maintenanceCountsPersonalExtensionsOnlyForCurrentRecipients() throws Exception {
        var admin=administrator();
        var id=deliverGame();
        assertEquals(1,openForMaintenance(admin,"bubble"));
        jdbc.update("update assignments set due=current_date-1 where id=?",id);
        em.clear();
        assertEquals(0,openForMaintenance(admin,"bubble"));
        act(work(id)+"/extend",Map.of("recipientUserIds",List.of(user),"due","2099-05-01"));
        assertEquals(1,openForMaintenance(admin,"bubble"));
        assertTrue(gameReportRow(id).path("canPlay").asBoolean());
        depart("none",204);
        assertEquals(0,openForMaintenance(admin,"bubble"));
        returnWithPermission();
        assertTrue(read(issue(id,"A",1)).hasNonNull("clientAttemptId"));
        assertEquals(1,openForMaintenance(admin,"bubble"));
    }

    @Test void maintenanceCountsOnlyTheLessonsDeliveredInTheOpenMakeup() throws Exception {
        var admin=administrator();
        String id=deliverTwoLessons();
        jdbc.update("update assignments set due=current_date-1 where id=?",id);
        em.clear();
        finish(id,"close");
        String child=addMakeup(id,1);
        assertEquals(1,learn(get("/api/learner/assignments/"+child)).path("lessonIds").size());
        assertEquals(1,openForMaintenance(admin,"bubble"));
        assertEquals(0,openForMaintenance(admin,"graph-basics"));
        finish(child,"cancel");
        assertEquals(0,openForMaintenance(admin,"bubble"));
    }

    @Test void maintenanceAndUpcomingAgreeOnAPersonalReplacementAfterExpiry() throws Exception {
        var admin=administrator();
        String id=startTwoLessons();
        jdbc.update("update assignments set due=current_date-1 where id=?",id);
        em.clear();
        var scope=Map.of("bubble",List.of(1));
        confirmIncident(id,scope);
        var tomorrow=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(1);
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA",
                "due",tomorrow.toString(),"stages",scope));
        assertUpcoming(id,true);
        assertEquals(1,openForMaintenance(admin,"bubble"));
        assertEquals(0,openForMaintenance(admin,"graph-basics"));
        read(issue(id,"A",1));
        mvc.perform(issue(id,"B",1)).andExpect(status().isConflict());
        assertUpcoming(id,false);
        assertEquals(0,openForMaintenance(admin,"bubble"));
    }

    private void dueTomorrow(String table, String id) {
        jdbc.update("update "+table+" set due=(clock_timestamp() at time zone 'Asia/Ho_Chi_Minh')::date+1 where id=?",id);
        em.clear();
    }

    private void assertUpcoming(String id, boolean expected) throws Exception {
        var summary=instruct(get("/api/instructor/student-results?classId="+classroom)).at("/students/0");
        var enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",String.class,classroom,user);
        var full=instruct(get(room()+"/students/"+enrollment+"/progress"));
        var detail=rowById(full.path(id.equals(quiz)?"quizzes":"assignments"),id);
        assertEquals(expected,summary.hasNonNull(id.equals(quiz)?"nextQuizDueAt":"nextGameDueAt"));
        assertEquals(expected,gameReportRow(id).path("canPlay").asBoolean());
        assertEquals("OPEN",detail.path("reception").asText());
        assertEquals(expected?"DUE_SOON":"NONE",detail.path("timing").asText());
        assertEquals(expected,detail.path("canPlay").asBoolean(!expected));
    }

    @Test void unavailableQuizDeadlineIsNotUpcomingDuringClassLockOrAfterAnExpiredReplacement() throws Exception {
        dueTomorrow("quizzes",quiz);
        var admin=administrator();
        String lock="/api/admin/classes/"+classroom+"/lock";
        for (boolean locked : List.of(true,false)) {
            read(body(put(lock),Map.of("locked",locked)).session(admin).with(csrf()));
            em.flush(); em.clear();
            assertUpcoming(quiz,!locked);
            assertEquals(!locked,instruct(get("/api/instructor/student-results?classId="+classroom))
                    .at("/students/0").hasNonNull("nextDue"));
        }
        start("first");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        em.clear();
        var tomorrow=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(1);
        act(work(quiz)+"/extend",Map.of("recipientUserIds",List.of(user),"due",tomorrow.toString()));
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isConflict());
        assertUpcoming(quiz,false);
    }

    @Test void progressSeparatesPersonalMidnightFromAnEndOfDayAndIncludesMakeups() throws Exception {
        String game = deliverGame();
        act(work(quiz)+"/extend", Map.of("due","2099-01-16","dueTime","00:00","recipientUserIds", List.of(user)));
        String report="/api/instructor/student-results?classId="+classroom;
        var student = instruct(get(report)).at("/students/0");
        assertEquals("2099-01-15T17:00:00Z", student.path("nextQuizDueAt").asText());
        assertTrue(student.path("nextQuizPreciseDeadline").asBoolean());
        assertEquals("2099-02-01T17:00:00Z", student.path("nextGameDueAt").asText());
        assertFalse(student.path("nextGamePreciseDeadline").asBoolean(true));
        assertTrue(learn(get(path)).path("preciseDeadline").asBoolean());
        assertTrue(gameRow(quiz).path("preciseDeadline").asBoolean());
        assertFalse(gameRow(game).path("preciseDeadline").asBoolean(true));
        act(work(quiz)+"/extend",Map.of("due","2099-01-10"));
        assertTrue(learn(get(path)).path("preciseDeadline").asBoolean());
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/makeup", Map.of("due","2099-04-20","reason","Lỗi kỹ thuật","recipientUserIds",List.of(user)));
        var makeup = instruct(get(report)).at("/students/0");
        assertEquals("2099-04-20T17:00:00Z",makeup.path("nextQuizDueAt").asText());
        assertFalse(makeup.path("nextQuizPreciseDeadline").asBoolean(true));
        assertEquals(1,makeup.path("quizzesSubmitted").asInt());
    }


    @Test void archivedQuizRemainsReviewableWithoutChangingTheFrozenExport() throws Exception {
        String rel="/api/instructor/quizzes/"+quiz+"/answers";
        mvc.perform(body(put(rel),Map.of("published",true)).session(teacher).with(csrf())).andExpect(status().isConflict());
        var receipt=learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        finish(quiz,"close");
        assertTrue(learn(get(path)).path("questions").isEmpty());
        act(room()+"/export",Map.of());
        byte[] frozen=download();
        mvc.perform(delete("/api/instructor/quizzes/"+quiz).session(teacher).with(csrf())).andExpect(status().isNoContent());
        em.flush();em.clear();
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isNoContent());
        em.flush();em.clear();
        int before=learn(get("/api/learner/game-notifications")).size();
        for(boolean value: new boolean[]{true,false,true}){
            instruct(body(put(rel),Map.of("published",value)));em.flush();em.clear();
            var work=book().at("/works/0");
            assertTrue(work.hasNonNull("answersPublished"));
            assertEquals(value,work.path("answersPublished").asBoolean());
            assertTrue(work.path("answersEverPublished").asBoolean());
            assertEquals("Closed",work.path("status").asText());
            assertEquals(value,!learn(get(path)).path("questions").isEmpty());
            var history=learn(get(path+"/attempts"));
            assertEquals(value,!history.at("/0/answers").isEmpty());
            assertEquals(receipt.path("id"),history.at("/0/id"));
            assertEquals(receipt.path("score"),history.at("/0/score"));
            assertEquals(1,history.size());
            assertArrayEquals(frozen,download());
        }
        assertEquals(before,learn(get("/api/learner/game-notifications")).size());
    }

    private static final String INBOX="/api/learner/game-notifications";
    private static final String SCHEDULE="/api/admin/maintenance-schedule";
    private String bearer(String role) throws Exception {
        var login=read(body(post("/api/game/auth/login"),Map.of("email",role+"@algoventure.edu",
                "password",role.equals("admin")?"Admin@Test123":"Instructor@Test123")));
        return "Bearer "+login.path("token").asText();
    }
    private long version(String key) throws Exception {
        return learn(get("/api/game/me/sync-status")).path(key+"Version").asLong();
    }

    @Test void scheduleRetryPreservesTheFirstReadAndOneAuditForEachIntentionalEvent() throws Exception {
        var admin=administrator();
        var payload=new LinkedHashMap<String,Object>();
        payload.put("startsAt","2098-01-02T13:00:00Z");
        payload.put("endsAt","2098-01-02T14:00:00Z");
        payload.put("message","Lịch bảo trì thử");
        String audit="select count(*) from audit_events where action='maintenance.schedule'";
        int before=jdbc.queryForObject(audit,Integer.class);
        for(int event=0;event<3;event++) {
            // The first pair exercises the request format used before eventId.
            if (event!=0) payload.put("eventId",UUID.randomUUID());
            mvc.perform(body(post(SCHEDULE),payload).session(admin).with(csrf())).andExpect(status().isNoContent());
            var first=learn(get(INBOX)).get(0);
            assertTrue(first.path("message").asText().contains("20:00 02/01/2098 – 21:00 02/01/2098 (UTC+7)"));
            String mark=INBOX+"/"+first.path("id").asText()+"/read";
            mvc.perform(post(mark).header("Authorization",token)).andExpect(status().isNoContent());
            var readVersion=version("notifications");
            mvc.perform(post(mark).header("Authorization",token)).andExpect(status().isNoContent());
            mvc.perform(body(post(SCHEDULE),payload).session(admin).with(csrf())).andExpect(status().isNoContent());
            em.flush();
            var feed=learn(get(INBOX));
            assertEquals(event+1,feed.size());
            assertEquals(first.path("id"),feed.at("/0/id"));
            assertTrue(feed.at("/0/read").asBoolean());
            assertEquals(readVersion,version("notifications"));
            assertEquals(before+event+1,jdbc.queryForObject(audit,Integer.class));
        }
        payload.put("message","Khác nội dung nhưng dùng lại mã");
        mvc.perform(body(post(SCHEDULE),payload).session(admin).with(csrf())).andExpect(status().isConflict());
    }

    @Test void aFormerLearnerOnlySeesMaintenanceAfterBecomingAnInstructor() throws Exception {
        var admin=administrator();
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        var existing=learn(get(INBOX)).get(0);
        assertEquals("QUIZ_COMPLETED",existing.path("kind").asText());
        depart("none",204);
        String email=jdbc.queryForObject("select email from app_users where id=?",String.class,user);
        read(body(put("/api/admin/users/"+user+"/role"),Map.of("role","instructor")).session(admin).with(csrf()));
        em.flush();em.clear();
        var web=(MockHttpSession)mvc.perform(body(post("/api/auth/login").with(csrf()),
                Map.of("email",email,"password","Learner@Test123"))).andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
        finish(quiz,"cancel");
        String own="/api/instructor/notices";
        assertTrue(read(get(own).session(web)).isEmpty());
        mvc.perform(post(own+"/"+existing.path("id").asText()+"/read").session(web).with(csrf()))
                .andExpect(status().isNotFound());
        assertEquals(List.of("QUIZ_COMPLETED"),jdbc.queryForList(
                "select kind from classroom_notices where user_id=?",String.class,user));
    }

    @Test void mapNoticesNeedBothALearnerAndAConfirmedScore() throws Exception {
        var points=new edu.algoventure.dto.response.LessonAttemptScore(UUID.randomUUID().toString(),null,4,0,820,3);
        lifecycle.completedMap(user,"bubble",1,null);
        assertTrue(learn(get(INBOX)).isEmpty());
        for (String email : List.of("instructor@algoventure.edu","admin@algoventure.edu")) {
            var id=jdbc.queryForObject("select id from app_users where email=?",String.class,email);
            lifecycle.completedMap(id,"bubble",1,points);
            assertEquals(0,jdbc.queryForObject("""
                select count(*) from classroom_notices where user_id=? and kind='MAP_COMPLETED'
                """,Integer.class,id));
        }
        mvc.perform(get(INBOX).header("Authorization",bearer("admin"))).andExpect(status().isForbidden());
        lifecycle.completedMap(user,"bubble",1,points);
        lifecycle.completedMap(user,"bubble",1,points);
        var feed=learn(get(INBOX));
        assertEquals(1,feed.size());
        assertTrue(feed.at("/0/message").asText().contains("82/100"));
    }

    @Test void aLegacyNoticeWithNoPointsIsCompletedInPlaceWithoutResettingItsReadTime() throws Exception {
        String id=deliverGame();
        String key="stage:"+id+":bubble:1";
        jdbc.update("""
            insert into classroom_notices(user_id,event_key,kind,title,message,lesson_id,work_id,class_id,read_at)
            values (?,'map:bubble:1','MAP_COMPLETED','Bản đồ','bubble • Chặng 1','bubble',null,null,now()),
                   (?,?,'STAGE_COMPLETED','Bộ thử thách','Hoàn thành bubble • Chặng 1','bubble',?,?,now())
            """,user,user,key,id,classroom);
        String snapshot="select id,read_at from classroom_notices where user_id=? order by id";
        var original=jdbc.queryForList(snapshot,user);
        assertTrue(learn(get(INBOX)).isEmpty());
        var points=new edu.algoventure.dto.response.LessonAttemptScore(UUID.randomUUID().toString(),null,4,0,810,3);
        lifecycle.completedMap(user,"bubble",1,points);
        stageReceipt(id,"bubble",1,900);
        lifecycle.notifyGame(classroom,id,user,"bubble",1,90.);
        var repaired=learn(get(INBOX));
        assertEquals(2,repaired.size());
        assertTrue(repaired.at("/0/message").asText().contains("90/100"));
        assertTrue(repaired.at("/1/message").asText().contains("81/100"));
        assertTrue(repaired.at("/0/read").asBoolean() && repaired.at("/1/read").asBoolean());
        assertEquals(original,jdbc.queryForList(snapshot,user));
        stageReceipt(id,"bubble",1,1000);
        lifecycle.notifyGame(classroom,id,user,"bubble",1,100.);
        assertEquals(repaired,learn(get(INBOX)));
    }

    @Test void gameNoticeWaitsForPointsAndAnImprovementRefreshesOnlyTheGrade() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        long issued=version("classrooms");
        stageReceipt(id,"bubble",1,800);
        assertNotEquals(issued,version("classrooms"));
        read(issue(id,"A",3));
        stageReceipt(id,"bubble",3,900);
        jdbc.update("""
            update accepted_attempts set score=null,stars=null,verified_errors=null,valid_moves=null,time_score=null
             where assignment_id=? and stage=3
            """,id);
        lifecycle.notifyGame(classroom,id,user,"bubble",3,null);
        assertFalse(gameReportRow(id).hasNonNull("score"));
        assertTrue(learn(get(INBOX)).isEmpty());
        stageReceipt(id,"bubble",3,900);
        lifecycle.notifyGame(classroom,id,user,"bubble",3,90.);
        var feed=learn(get(INBOX));
        assertEquals(List.of("SET_COMPLETED","STAGE_COMPLETED"),feed.findValuesAsText("kind"));
        assertTrue(feed.at("/0/message").asText().contains("85/100"));
        assertTrue(feed.at("/1/message").asText().contains("90/100"));
        long prior=version("classrooms");
        stageReceipt(id,"bubble",3,1000);
        lifecycle.notifyGame(classroom,id,user,"bubble",3,100.);
        assertNotEquals(prior,version("classrooms"));
        assertEquals(90.,gameReportRow(id).path("score").asDouble());
        assertEquals(feed,learn(get(INBOX)));
    }

    @Test void partialSetDoesNotPublishAnIntermediateScoreWhenTimelyStagesSettleAfterTheDeadline() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        jdbc.update("update assignments set due='2020-01-01' where id=?", id);
        em.clear();
        // The controller has accepted both writes in time. Reproduce the two receipt
        // commits, leaving expiry to run only after the final write releases its lock.
        stageReceipt(id,"bubble",1,900);
        lifecycle.notifyGame(classroom,id,user,"bubble",1,90.);
        assertEquals(List.of("STAGE_COMPLETED"),learn(get(INBOX)).findValuesAsText("kind"));
        stageReceipt(id,"bubble",3,800);
        lifecycle.notifyGame(classroom,id,user,"bubble",3,80.);
        finish(id,"close");
        var feed=learn(get(INBOX));
        assertEquals(List.of("WORK_CLOSED","SET_COMPLETED","STAGE_COMPLETED","STAGE_COMPLETED"),
                feed.findValuesAsText("kind"));
        assertTrue(feed.at("/1/message").asText().endsWith("85/100"));
    }

    @Test void formerLearnerCanDistinguishOriginalAndArchivedCanceledMakeup() throws Exception {
        String id=deliverGame();
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        finish(id,"close");
        var stage=Map.of("bubble",List.of(1));
        confirmIncident(id,stage);
        act(work(id)+"/makeup",Map.of("recipientUserIds",List.of(user),"reason","QA",
                "due","2099-03-01","stages",stage));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,id);
        read(issue(child,"A",1));
        stageReceipt(child,"bubble",1,900);
        finish(child,"close");
        mvc.perform(delete(work(child)).session(teacher).with(csrf())).andExpect(status().isNoContent());
        em.flush(); em.clear();
        start("first");
        start("second");
        depart("none",204);
        var parent=historyRow(id);
        var copy=historyRow(child);
        assertEquals("DEVICE_CHANGED",historyRow(quiz).get("reason").asText());
        assertEquals("BLANK_PAPER",historyRow(quiz).get("quizOutcome").asText());
        assertEquals("Closed",copy.path("status").asText());
        assertFalse(parent.hasNonNull("parentId"));
        assertEquals(id,copy.path("parentId").asText());
        assertEquals(parent.get("title"),copy.get("parentTitle"));
        assertEquals(45,parent.get("score").asInt());
        assertEquals(90,copy.get("score").asInt());
        finish(id,"cancel");
        finish(quiz,"cancel");
        var canceled=historyRow(child);
        assertEquals(0,canceled.get("score").asInt());
        assertEquals(id,canceled.path("parentId").asText());
        assertEquals("Canceled",canceled.get("status").asText());
        assertEquals("Canceled",historyRow(id).get("status").asText());
        assertFalse(historyRow(quiz).hasNonNull("quizOutcome"));
        var ins=rowById(instruct(get("/api/instructor/state")).path("assignments"),child);
        assertEquals("Canceled",ins.get("status").asText());
        assertTrue(ins.hasNonNull("archivedAt"));
        assertEquals("Canceled",rowById(book().path("works"),child).get("status").asText());
    }

    @Test void gameMakeupNoticesIdentifyTheClassAndDistinguishBothMarks() throws Exception {
        String id=deliverGame();
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        finish(id,"close");
        var stage=Map.of("bubble",List.of(1));
        confirmIncident(id,stage);
        act(work(id)+"/makeup",Map.of("recipientUserIds",List.of(user),"reason","Sự cố",
                "due","2099-03-01","stages",stage));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,id);
        read(issue(child,"A",1));
        stageReceipt(child,"bubble",1,900);
        lifecycle.notifyGame(classroom,child,user,"bubble",1,90.);
        var completed=learn(get(INBOX)).get(0);
        assertEquals("SET_COMPLETED",completed.path("kind").asText());
        assertTrue(completed.path("message").asText().contains("Điểm phần bù 90/100"));
        assertTrue(completed.path("message").asText().contains("Điểm bộ gốc 45/100"));
        finish(child,"cancel");
        var canceled=learn(get(INBOX)).get(0);
        assertEquals("WORK_CANCELED",canceled.path("kind").asText());
        assertEquals(child,canceled.path("assignmentId").asText());
        assertEquals(completed.path("title"),canceled.path("title"));
        assertTrue(canceled.path("title").asText().contains("Đợt bù"));
        assertTrue(canceled.path("title").asText().contains(
                jdbc.queryForObject("select name from classrooms where id=?",String.class,classroom)));
    }

    @Test void schedulingAndActiveOutagesReachBothRolesAndLeaveAnAuditTrail() throws Exception {
        var admin=administrator();
        var instructorToken=bearer("instructor");
        var now=java.time.Instant.now();
        em.flush();
        int before=jdbc.queryForObject("select count(*) from audit_events where action='maintenance.schedule'",Integer.class);
        mvc.perform(body(post("/api/admin/maintenance-schedule"),Map.of("startsAt",now.plusSeconds(3600).toString(),
                "endsAt",now.plusSeconds(7200).toString(),"message","D schedule")).session(admin).with(csrf()))
                .andExpect(status().isNoContent());
        em.flush();em.clear();
        assertEquals(before+1,jdbc.queryForObject("select count(*) from audit_events where action='maintenance.schedule'",Integer.class));
        assertTrue(instruct(get("/api/instructor/notices")).toString().contains("D schedule"));
        assertTrue(learn(get("/api/learner/game-notifications")).toString().contains("D schedule"));
        assertEquals(0,jdbc.queryForObject("select count(*) from classroom_notices n join app_users u on u.id=n.user_id where u.role=0 and n.message like '%D schedule%'",Integer.class));
        read(body(put("/api/admin/settings"),Map.of("maintenance",true,"maintenanceReason","D service",
                "maintenanceEstimatedEndAt",now.plusSeconds(3600).toString())).session(admin).with(csrf()));
        em.flush();em.clear();
        var first=instruct(get("/api/instructor/notices")).get(0);
        assertTrue(first.toString().contains("D service"));
        var learnerFirst=learn(get(INBOX)).get(0);
        assertTrue(learnerFirst.toString().contains("D service"));
        String readOnGame=INBOX+"/"+first.path("id").asText()+"/read";
        mvc.perform(post(readOnGame).header("Authorization",token)).andExpect(status().isNotFound());
        mvc.perform(post(readOnGame).header("Authorization",instructorToken)).andExpect(status().isNoContent());
        assertTrue(instruct(get("/api/instructor/notices")).at("/0/read").asBoolean());
        mvc.perform(post(INBOX+"/"+learnerFirst.path("id").asText()+"/read").header("Authorization",token))
                .andExpect(status().isNoContent());
        assertTrue(learn(get(INBOX)).at("/0/read").asBoolean());
        String mark="/api/instructor/notices/"+first.path("id").asText()+"/read";
        mvc.perform(post(mark).session(teacher).with(csrf())).andExpect(status().isNoContent());
        assertTrue(instruct(get("/api/instructor/notices")).get(0).path("read").asBoolean());
        mvc.perform(get(room()+"/gradebook").session(teacher)).andExpect(status().isServiceUnavailable());
    }

    private MockHttpServletRequestBuilder scene(MockHttpSession admin,String state,int version,boolean compatible) throws Exception {
        return scene(admin,"bubble",state,version,compatible);
    }
    private MockHttpServletRequestBuilder scene(MockHttpSession admin,String lesson,String state,int version,boolean compatible) throws Exception {
        var data=new LinkedHashMap<String,Object>();
        data.put("difficulty","Easy");data.put("status",state);
        data.put("sceneVersion",version);data.put("compatibleWithPrevious",compatible);
        if(state.equals("Draft")) data.put("maintenanceEstimatedEndAt","2099-01-04T08:00:00Z");
        data.put("config",Map.of("timeLimit",300,"starThresholds",List.of(100,200,300),"hintsAllowed",true,"prerequisites",List.of()));
        return body(put("/api/admin/algorithms/"+lesson),data).session(admin).with(csrf());
    }

    private void updateScene(MockHttpSession admin,String state,int version,boolean compatible)throws Exception{
        read(scene(admin,state,version,compatible));
        em.flush();em.clear();
    }

    @Test void graphSubmittedDuringMaintenanceCanRetryOnceWithTheOriginalBoard() throws Exception {
        String lesson="graph-basics";
        String work=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,
                "title","Graph","description","","status","Active","due","2099-01-01",
                "lessonIds",List.of(lesson)))).path("id").asText();
        em.flush();em.clear();
        var board=learn(post("/api/game/me/graph-challenges").param("lessonId",lesson).param("client","web")
                .param("level","0").param("assignmentId",work).header("X-Classroom-Device","first"));
        var actions=List.of(0,2,5,9).stream().map(i->Map.of("action","build","index",i)).toList();
        String key=board.path("clientAttemptId").asText();
        var proof=Map.of("clientAttemptId",key,"lessonId",lesson,"stage",1,"actions",actions,"assignmentId",work);
        var admin=administrator();
        for(String status:List.of("Draft","Published")) {
            var state=Map.of("difficulty","Easy","status",status,"config",Map.of("timeLimit",300,
                    "starThresholds",List.of(100,200,300),"hintsAllowed",true,"prerequisites",List.of()));
            read(body(put("/api/admin/algorithms/"+lesson),state).session(admin).with(csrf()));
            em.flush();em.clear();
            var req=body(post("/api/game/me/completions"),proof).header("X-Classroom-Device","first").header("Authorization",token);
            if(status.equals("Draft")) {
                mvc.perform(req).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALGORITHM_MAINTENANCE"));
            } else {
                read(req);
                read(req);
            }
            assertEquals(status.equals("Draft")?0:1,jdbc.queryForObject(
                    "select count(*) from accepted_attempts where user_id=? and client_attempt_id=?",Integer.class,user,key));
        }
    }

    @Test void compatibleScenePreservesTheIssuedBoardAndUsesNewVersionForNewStarts() throws Exception {
        var admin=administrator();
        String id=deliverGame();
        var original=read(issue(id,"first",1).param("clientRequestId",user));
        mvc.perform(scene(admin,"Published",2,true)).andExpect(status().isConflict());
        updateScene(admin,"Draft",1,true);
        assertTrue(instruct(get("/api/instructor/notices")).toString().contains("15:00 04/01/2099"));
        assertTrue(learn(get("/api/learner/game-notifications")).toString().contains("15:00 04/01/2099"));
        mvc.perform(issue(id,"first",1).param("clientRequestId",user)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALGORITHM_MAINTENANCE"));
        updateScene(admin,"Published",2,true);
        var resumed=read(issue(id,"first",1).param("clientRequestId",user));
        assertEquals(original.path("clientAttemptId"),resumed.path("clientAttemptId"));
        assertEquals(original.path("input"),resumed.path("input"));
        assertEquals(original.path("sortOrder"),resumed.path("sortOrder"));
        read(issue(id,"first",1));
        assertEquals(List.of(1,2),jdbc.queryForList("select scene_version from game_challenges where assignment_id=? order by scene_version",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("select count(*) from classroom_incidents where work_id=?",Integer.class,id));
    }

    @Test void incompatibleSceneFlagsOnlyUnfinishedWorkAndDoesNotEraseScoresOrExtendDeadlines() throws Exception {
        var admin=administrator();
        String done=deliverGame(),pending=deliverGame(),untouched=deliverGame();
        var accepted=read(issue(done,"first",1));
        stageReceipt(done,"bubble",1,900);
        jdbc.update("update accepted_attempts set client_attempt_id=? where assignment_id=?",
                accepted.path("clientAttemptId").asText(),done);
        var original=read(issue(pending,"first",1).param("clientRequestId",user));
        var deadline=learn(get("/api/learner/assignments/"+pending)).path("dueAt");
        assertTrue(deadline.isTextual());
        updateScene(admin,"Draft",1,true);
        updateScene(admin,"Draft",2,false);
        updateScene(admin,"Published",2,true);
        assertEquals(List.of(pending),jdbc.queryForList("select work_id from classroom_incidents where user_id=? and status='VERIFYING'",String.class,user));
        assertEquals("VERIFYING",gameReportRow(pending).path("incidentStatus").asText());
        assertEquals(deadline,learn(get("/api/learner/assignments/"+pending)).path("dueAt"));
        assertEquals(90,gameReportRow(done).at("/best/bubble/1").asInt());
        mvc.perform(issue(pending,"first",1).param("clientRequestId",user).header("X-Classroom-Scene-Version","2"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHALLENGE_VERSION_CHANGED"));
        mvc.perform(issue(untouched,"first",1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCENE_UPDATE_REQUIRED"));
        var fresh=read(issue(untouched,"first",1).header("X-Classroom-Scene-Version","2"));
        assertNotEquals(original.path("clientAttemptId"),fresh.path("clientAttemptId"));
        assertEquals(2,jdbc.queryForObject("select scene_version from game_challenges where assignment_id=?",Integer.class,untouched));
        assertEquals(1,jdbc.queryForObject("select count(*) from game_challenges where assignment_id=?",Integer.class,pending));
        assertEquals(0,jdbc.queryForObject("select count(*) from classroom_game_replacements where work_id=?",Integer.class,pending));
        mvc.perform(scene(admin,"Draft",1,true)).andExpect(status().isConflict());
    }

    @Test void overlappingTechnicalInterruptionsPreserveTimeButNotExtraDeadline() throws Exception {
        var games=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Resume",
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("bubble"),
                "lessonConfigs",Map.of("bubble",Map.of("timeLimitSeconds",60)))));
        String id=games.path("id").asText();
        em.flush(); em.clear();
        var play=issue(id,"A",1).param("clientRequestId",UUID.randomUUID().toString());
        var original=read(play);
        String deck=original.path("clientAttemptId").asText();
        em.flush(); em.clear();
        jdbc.update("update game_challenges set issued_at=clock_timestamp()-interval '80 seconds' where id=?",deck);
        jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select ?,issued_at + interval '10 seconds', issued_at + interval '45 seconds' from game_challenges where id=?
            ""","class:"+classroom,deck);
        jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select 'lesson:bubble',issued_at + interval '25 seconds', issued_at + interval '55 seconds' from game_challenges where id=?
            """,deck);
        var resumed=read(play);
        assertEquals(original.path("input"),resumed.path("input"));
        long elapsed=resumed.path("elapsedSinceIssueMs").asLong();
        assertTrue(elapsed>=34000 && elapsed<40000,"elapsed "+elapsed);
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        act(work(id)+"/extend",Map.of("due","2099-04-01"));
        var frozen=learn(get("/api/learner/assignments/"+id));
        assertFalse(frozen.path("canPlay").asBoolean());
        assertEquals("DEADLINE",frozen.path("reason").asText());
    }

    @Test void lessonAwardUnlocksReplayAndScopedMakeupEvenWithOneLostPrerequisiteReceipt() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,900);
        stageReceipt(id,"bubble",3,800);
        jdbc.update("""
            insert into completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,progress_recorded)
            select ?,user_id,lesson_id,1,assignment_id,completed_at,true,false from accepted_attempts
            where assignment_id=? and stage=3
            """,UUID.randomUUID().toString(),id);
        jdbc.update("delete from accepted_attempts where assignment_id=? and stage=1",id);
        var lost=gameReportRow(id);
        assertTrue(lost.path("missingScore").asBoolean());
        assertEquals("[1,3]",lost.at("/passed/bubble").toString());
        assertTrue(lost.at("/best/bubble/1").isMissingNode());
        read(issue(id,"A",3));
        finish(id,"close");
        var last=Map.of("bubble",List.of(3));
        incident(id,"CONFIRMED",last);
        act(work(id)+"/makeup",Map.of("recipientUserIds",List.of(user),"reason","QA",
                "due","2099-03-01","stages",last));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,id);
        var result=learn(get("/api/learner/assignments/"+child));
        assertTrue(result.path("canPlay").asBoolean());
        assertEquals("[3]",result.at("/assignedStages/bubble").toString());
        assertTrue(result.at("/lockedStages/bubble").isMissingNode());
        mvc.perform(issue(child,"A",1)).andExpect(status().is4xxClientError());
        read(issue(child,"A",3));
        assertTrue(gameReportRow(id).path("missingScore").asBoolean());
    }

    private String deliverTwoLessons() throws Exception {
        String id=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,
                "title","Two "+UUID.randomUUID(),"description","","status","Active","due","2099-02-01",
                "lessonIds",List.of("bubble","graph-basics")))).path("id").asText();
        em.flush(); em.clear();
        return id;
    }

    private String startTwoLessons() throws Exception {
        String id=deliverTwoLessons();
        read(issue(id,"A",1).param("clientRequestId",UUID.randomUUID().toString()));
        read(post("/api/game/me/graph-challenges").header("Authorization",token)
                .param("lessonId","graph-basics").param("client","web").param("level","0")
                .param("assignmentId",id).header("X-Classroom-Device","A").param("clientRequestId",UUID.randomUUID().toString()));
        return id;
    }

    @Test void independentSceneInterruptionsSurvivePartialConfirmationsAndGrants() throws Exception {
        String open=startTwoLessons(), confirmed=startTwoLessons(), both=startTwoLessons();
        var admin=administrator();
        var bubble=Map.of("bubble",List.of(1));
        var graph=Map.of("graph-basics",List.of(1));
        var all=Map.of("bubble",List.of(1),"graph-basics",List.of(1));
        updateScene(admin,"Draft",1,true);
        updateScene(admin,"Draft",2,false);
        updateScene(admin,"Published",2,true);
        incident(confirmed,"CONFIRMED",bubble);
        read(scene(admin,"graph-basics","Draft",1,true));
        read(scene(admin,"graph-basics","Draft",2,false));
        read(scene(admin,"graph-basics","Published",2,true));
        em.flush();em.clear();
        assertEquals(json.valueToTree(all),gameReportRow(open).path("incidentStages"));
        assertEquals(json.valueToTree(bubble),gameReportRow(confirmed).path("incidentStages"));
        assertEquals("CONFIRMED",gameReportRow(confirmed).path("incidentStatus").asText());
        incident(open,"CONFIRMED",bubble);
        for(String id:List.of(open,confirmed)) {
            act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","stages",bubble));
            var remaining=gameReportRow(id);
            assertEquals("VERIFYING",remaining.path("incidentStatus").asText());
            assertEquals(json.valueToTree(graph),remaining.path("incidentStages"));
            incident(id,"RESOLVED",Map.of());
            assertEquals("RESOLVED",gameReportRow(id).path("incidentStatus").asText());
        }
        incident(both,"CONFIRMED",all);
        act(work(both)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","stages",all));
        assertEquals("RESOLVED",gameReportRow(both).path("incidentStatus").asText());
    }

    @Test void extendingAfterPartialAutoSubmissionPreservesPersonalDeadlineInReportAndCsv() throws Exception {
        finish(quiz,"cancel");
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,800);
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        jdbc.update("update classroom_rights set deadline='2020-01-03 10:45:00+07' where work_id=?",id);
        em.clear();
        var original=gameReportRow(id);
        assertEquals("2020-01-03T03:45:00Z",original.path("submittedAt").asText());
        act(work(id)+"/extend",Map.of("due","2099-04-01","recipientUserIds",List.of(user)));
        var extended=gameReportRow(id);
        assertEquals(original.get("submittedAt"),extended.get("submittedAt"));
        assertEquals("DEADLINE",extended.path("reason").asText());
        assertEquals(40,extended.path("score").asInt());
        assertFalse(extended.path("canPlay").asBoolean());
        finish(id,"close");
        act(room()+"/export",Map.of());
        assertTrue(new String(download(),java.nio.charset.StandardCharsets.UTF_8).contains("2020-01-03T10:45+07:00"));
    }

    private String grantAfterPartialSubmission() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,800);
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        var last=Map.of("bubble",List.of(3));
        confirmIncident(id,last);
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA",
                "due","2099-03-01","stages",last));
        return id;
    }
    private void assertOriginalPartialResult(JsonNode result) {
        assertEquals(40,result.path("score").asInt());
        assertTrue(result.path("completed").asBoolean());
        assertEquals("2020-01-01T17:00:00Z",result.path("submittedAt").asText());
        assertEquals("DEADLINE",result.path("reason").asText());
    }

    @Test void closingUnusedGameGrantWhileAwayPreservesSubmissionWhenRejoining() throws Exception {
        var id=grantAfterPartialSubmission();
        depart("none",204);
        finish(id,"close");
        assertOriginalPartialResult(historyRow(id));
        returnWithPermission();
        assertOriginalPartialResult(gameReportRow(id));
        assertFalse(gameReportRow(id).path("canPlay").asBoolean());
    }

    @Test void closingExpiredUnusedGameGrantKeepsOriginalSubmissionReason() throws Exception {
        var id=grantAfterPartialSubmission();
        jdbc.update("update classroom_rights set deadline=clock_timestamp()-interval '1 minute' where work_id=?",id);
        em.clear();
        finish(id,"close");
        assertOriginalPartialResult(gameReportRow(id));
    }

    @Test void receiptReconcilesBrokenPointsAcrossAllReadsWithoutChangingEvidence() throws Exception {
        var payload=answers(start("first"),1,"a","c");
        var receipt=learn(body(post(path+"/attempts"),payload));
        em.flush(); em.clear();
        jdbc.update("update quiz_attempts set result=jsonb_set(result::jsonb,'{earnedPoints}','0')::text where quiz_id=?",quiz);
        assertEquals(200.0/3,gameReportRow(quiz).path("score").asDouble(),0.001);
        assertEquals(receipt,learn(get(path+"/attempts")).get(0));
        assertEquals(receipt,learn(body(post(path+"/attempts"),payload)));
        var enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",String.class,classroom,user);
        var report=instruct(get(room()+"/students/"+enrollment+"/quizzes/"+quiz));
        assertEquals(2,report.at("/attempts/items/0/earnedPoints").asInt());
        assertEquals(200.0/3,report.at("/attempts/items/0/score").asDouble(),0.001);
        finish(quiz,"close");
        act(room()+"/export",Map.of());
        var csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("\"66.67\""));
        assertFalse(csv.contains("Không có câu nào đúng đủ"));
        assertEquals("0",jdbc.queryForObject("select result::jsonb->>'earnedPoints' from quiz_attempts where quiz_id=?",String.class,quiz));
        assertEquals(1,jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id=?",Integer.class,quiz));
    }

    @Test void twoIndependentlyConsistentButDifferentReceiptsRequireVerificationBeforeExport() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush(); em.clear();
        jdbc.update("""
                update quiz_attempts set result=(result::jsonb ||
                    '{"score":0,"scorePercent":0,"earnedPoints":0}'::jsonb)::text,score=0 where quiz_id=?
                """,quiz);
        finish(quiz,"close");
        var result=gameReportRow(quiz);
        assertTrue(result.path("completed").asBoolean());
        assertEquals("VERIFYING",result.path("incidentStatus").asText());
        assertTrue(result.path("score").isNull());
        reject(room()+"/export",Map.of());
    }

    @Test void expiredQuizGrantCannotSilentlyReturnAfterABlanketExtension() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        act(work(quiz)+"/extend",Map.of("due","2099-03-01"));
        assertTrue(gameReportRow(quiz).path("replacement").asBoolean());
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        jdbc.update("update classroom_rights set deadline=clock_timestamp()-interval '1 minute' where work_id=?",quiz);
        em.clear();
        act(work(quiz)+"/extend",Map.of("due","2099-04-01"));
        var row=gameReportRow(quiz);
        assertFalse(row.path("replacement").asBoolean());
        assertFalse(row.path("canPlay").asBoolean());
        assertEquals(200.0/3,row.path("score").asDouble(),0.001);
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isConflict());
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        assertTrue(gameReportRow(quiz).path("canPlay").asBoolean());
    }

    @Test void aWeakerRetryCannotConcealAnUnresolvedReceiptConflict() throws Exception {
        var original=learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        start("first");start("second");
        em.flush();em.clear();
        jdbc.update("""
            update quiz_attempts set result=(result::jsonb ||
                '{"score":0,"scorePercent":0,"earnedPoints":0}'::jsonb)::text,score=0 where id=?
            """,original.path("id").asText());
        finish(quiz,"close");
        var row=gameReportRow(quiz);
        assertEquals("VERIFYING",row.path("incidentStatus").asText());
        assertTrue(row.path("score").isNull());
        assertTrue(row.path("missingScore").asBoolean());
        reject(room()+"/export",Map.of());
        incident(quiz,"CONFIRMED",Map.of());
        incident(quiz,"FINAL_LOSS",Map.of());
        assertEquals(0.0,gameReportRow(quiz).path("score").asDouble(-1));
        act(room()+"/export",Map.of());
    }

    @Test void personalExtensionDoesNotRestoreAnExpiredGameGrant() throws Exception {
        var id=grantAfterPartialSubmission();
        jdbc.update("update classroom_rights set deadline=clock_timestamp()-interval '1 minute' where work_id=?",id);
        em.clear();
        act(work(id)+"/extend",Map.of("due","2099-04-01","recipientUserIds",List.of(user)));
        var row=gameReportRow(id);
        assertOriginalPartialResult(row);
        assertFalse(row.path("canPlay").asBoolean());
        assertFalse(row.path("replacement").asBoolean());
        mvc.perform(issue(id,"A",3)).andExpect(status().isConflict());
    }

    @Test void ambiguousOldGrantIsNotAnInvitationToStart() throws Exception {
        start("first");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        depart("none",204);
        jdbc.update("update classroom_rights set replacement=false,replacement_at=null where work_id=?",quiz);
        returnWithPermission();
        assertFalse(learn(get(path)).path("canPlay").asBoolean());
        assertEquals("VERIFYING",gameReportRow(quiz).path("incidentStatus").asText());
        mvc.perform(body(post(path+"/start"),Map.of("deviceId","first")).header("Authorization",token))
                .andExpect(status().isConflict());
        incident(quiz,"CONFIRMED",Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        assertTrue(learn(get(path)).path("canPlay").asBoolean());
    }

    @Test void previewEnforcesSceneFloorAtEntryWithoutCreatingAnAttempt() throws Exception {
        var admin=administrator();
        String id=deliverGame();
        var login=read(body(post("/api/game/auth/login"),Map.of("email","instructor@algoventure.edu","password","Instructor@Test123")));
        var preview=get("/api/game/instructor-preview/assignments/"+id).param("lessonId","bubble").param("stage","1")
                .header("Authorization","Bearer "+login.path("token").asText());
        read(preview);
        updateScene(admin,"Draft",1,true);
        updateScene(admin,"Draft",2,false);
        updateScene(admin,"Published",2,true);
        mvc.perform(preview).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCENE_UPDATE_REQUIRED"));
        read(preview.header("X-Classroom-Scene-Version","2"));
        assertEquals(0,jdbc.queryForObject("select count(*) from game_challenges where assignment_id=?",Integer.class,id));
    }

    @Test void resolvingAnUnprovableLegacyGrantDoesNotLoopOrIssueAnAttempt() throws Exception {
        start("first");confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        jdbc.update("update classroom_rights set replacement=false,replacement_at=null where work_id=?",quiz);
        em.clear();
        assertEquals("VERIFYING",gameReportRow(quiz).path("incidentStatus").asText());
        incident(quiz,"RESOLVED",Map.of());
        assertEquals("RESOLVED",gameReportRow(quiz).path("incidentStatus").asText());
        assertFalse(learn(get(path)).path("canPlay").asBoolean());
        finish(quiz,"close");
        act(room()+"/export",Map.of());
    }

    @Test void unprovenGrantSurvivesDeadlineCloseAndBlocksExportUntilDecision() throws Exception {
        start("first");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        depart("none",204);
        jdbc.update("update classroom_rights set replacement=false,replacement_at=null where work_id=?",quiz);
        returnWithPermission();
        assertEquals("VERIFYING",gameReportRow(quiz).path("incidentStatus").asText());
        dueTomorrow("quizzes",quiz);
        assertUpcoming(quiz,false);
        jdbc.update("update quizzes set due=current_date-1 where id=?",quiz);
        em.clear();
        assertTrue(gameReportRow(quiz).path("score").isNull());
        finish(quiz,"close");
        var row=gameReportRow(quiz);
        assertEquals("VERIFYING",row.path("incidentStatus").asText());
        assertTrue(row.path("score").isNull());
        assertFalse(book().path("archiveBlockers").isEmpty());
        mvc.perform(delete(room()).session(teacher).with(csrf())).andExpect(status().isConflict());
        reject(room()+"/export",Map.of());
        incident(quiz,"RESOLVED",Map.of());
        assertEquals("NOT_STARTED",gameReportRow(quiz).path("reason").asText());
        act(room()+"/export",Map.of());
    }

    private String addMakeup(String id,int stage) throws Exception {
        var scope=Map.of("bubble",List.of(stage));
        confirmIncident(id,scope);
        act(work(id)+"/makeup",Map.of("recipientUserIds",List.of(user),"reason","QA",
                "due","2099-03-01","stages",scope));
        return jdbc.queryForObject("select w.id from classroom_work w join assignments a on a.id=w.id where parent_id=? and a.status='Active'",String.class,id);
    }
    private String closedOriginal() throws Exception {
        String id=deliverGame();
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        finish(id,"close");
        return id;
    }

    @Test void gameSubmissionTimeFromMakeupHasItsOwnSourceAndDeadline() throws Exception {
        var id=closedOriginal();var child=addMakeup(id,1);
        read(issue(child,"A",1));stageReceipt(child,"bubble",1,900);
        lifecycle.notifyGame(classroom,child,user,"bubble",1,90.);
        finish(child,"close");finish(quiz,"cancel");
        var row=gameReportRow(id);
        assertEquals(child,row.path("creditedMakeupId").asText());
        assertEquals(gameReportRow(child).get("dueAt"),row.get("creditedMakeupDueAt"));
        assertEquals(gameReportRow(child).get("submittedAt"),row.get("submittedAt"));
        assertEquals(45,row.path("score").asInt());
        act(room()+"/export",Map.of());
        var csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csv.contains("Giờ nộp từ đợt bù #"+child));
        assertTrue(csv.contains("Hạn đợt bù 2099-03-02T00:00+07:00"));
        assertFalse(csv.contains("Điểm và giờ nộp từ đợt bù #"+child));
    }

    @Test void cancelCannotStrandALaterMakeupWithoutPrerequisites() throws Exception {
        var id=closedOriginal();var one=addMakeup(id,1);
        read(issue(one,"A",1));stageReceipt(one,"bubble",1,900);finish(one,"close");
        var two=addMakeup(id,3);
        reject(work(one)+"/cancel",Map.of("reason","QA"));
        read(issue(two,"A",3));
        finish(two,"cancel");
        finish(one,"cancel");
        assertTrue(gameReportRow(id).at("/passed/bubble").isEmpty());
    }

    @Test void blockedLegacyMakeupDoesNotAdvertiseAnUnplayableStage() throws Exception {
        var id=closedOriginal();
        var one=addMakeup(id,1);
        read(issue(one,"A",1));
        stageReceipt(one,"bubble",1,900);
        finish(one,"close");
        var two=addMakeup(id,3);
        // An old cancellation could have removed the only prerequisite before this check existed.
        jdbc.update("update classroom_work set canceled_at=clock_timestamp(),cancel_reason='old' where id=?",one);
        dueTomorrow("assignments",two);
        assertUpcoming(two,false);
        assertFalse(learn(get("/api/learner/assignments/"+two)).path("canPlay").asBoolean());
        assertFalse(gameReportRow(two).path("canPlay").asBoolean());
        assertTrue(rowById(book().path("works"),two).path("blocker").asText().contains("chặng"));
        reject(work(two)+"/extend",Map.of("due","2099-04-01"));
        finish(two,"cancel");
    }

    @Test void laterMakeupCannotRelabelAnEarlierPartialAutoSubmission() throws Exception {
        String id=deliverGame();
        read(issue(id,"A",1));
        stageReceipt(id,"bubble",1,800);
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);
        em.clear();
        finish(id,"close");
        var original=gameReportRow(id);
        assertOriginalPartialResult(original);
        String child=addMakeup(id,3);
        read(issue(child,"A",3));
        stageReceipt(child,"bubble",3,900);
        finish(child,"close");
        var updated=gameReportRow(id);
        assertEquals(85,updated.path("score").asInt());
        assertEquals(original.get("submittedAt"),updated.get("submittedAt"));
        assertEquals("DEADLINE",updated.path("reason").asText());
        assertFalse(updated.hasNonNull("creditedMakeupId"));
    }

    @Test void independentGameReplacementsProtectBothCells() throws Exception {
        var id=startTwoLessons();var admin=administrator();
        var bubble=Map.of("bubble",List.of(1));var graph=Map.of("graph-basics",List.of(1));
        updateScene(admin,"Draft",1,true); updateScene(admin,"Draft",2,false);updateScene(admin,"Published",2,true);
        incident(id,"CONFIRMED",bubble);
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","stages",bubble));
        var first=read(issue(id,"A",1).header("X-Classroom-Scene-Version","2"));
        read(scene(admin,"graph-basics","Draft",1,true));
        read(scene(admin,"graph-basics","Draft",2,false));
        read(scene(admin,"graph-basics","Published",2,true));
        em.flush();em.clear();
        incident(id,"CONFIRMED",graph);
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","stages",graph));
        var row=gameReportRow(id);
        assertTrue(row.path("replacement").asBoolean());
        assertEquals(1,row.at("/replacementStages/bubble/0").asInt());
        assertEquals(1,row.at("/replacementStages/graph-basics/0").asInt());
        assertFalse(rowById(book().path("works"),id).path("canClose").asBoolean());
        confirmIncident(id,bubble);
        reject(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","stages",bubble));
        incident(id,"RESOLVED",Map.of());
        // The still valid Bubble board predates the second grant. Its receipt must
        // count, but that alone must not consume the outstanding Graph right.
        stageReceipt(id,"bubble",1,850);
        jdbc.update("update accepted_attempts set client_attempt_id=? where assignment_id=? and lesson_id='bubble'",
                first.path("clientAttemptId").asText(),id);
        assertTrue(gameReportRow(id).path("replacement").asBoolean());
        var fresh=learn(post("/api/game/me/graph-challenges").param("lessonId","graph-basics").param("client","web")
                .param("level","0").param("assignmentId",id)
                .header("X-Classroom-Device","A").header("X-Classroom-Scene-Version","2"));
        var actions=List.of(0,2,5,9).stream().map(i->Map.of("action","build","index",i)).toList();
        var proof=Map.of("clientAttemptId",fresh.path("clientAttemptId").asText(),"lessonId","graph-basics",
                "stage",1,"actions",actions,"assignmentId",id);
        learn(body(post("/api/game/me/completions"),proof).header("X-Classroom-Device","A")
                .header("X-Classroom-Scene-Version","2"));
        assertFalse(gameReportRow(id).path("replacement").asBoolean());
        assertTrue(rowById(book().path("works"),id).path("canClose").asBoolean());
    }

    @Test void passingAllStagesBeforeCutoffDoesNotBecomeAutoSubmission() throws Exception {
        var id=deliverGame();
        read(issue(id,"A",1));stageReceipt(id,"bubble",1,800);read(issue(id,"A",3));stageReceipt(id,"bubble",3,900);
        jdbc.update("update classroom_rights set started_at=clock_timestamp()-interval '5 minutes' where work_id=?",id);
        jdbc.update("update accepted_attempts set completed_at=clock_timestamp()-interval '3 minutes' where assignment_id=?",id);
        em.clear();
        var completed=gameReportRow(id);
        jdbc.update("""
              update assignments set due=(clock_timestamp() at time zone 'Asia/Ho_Chi_Minh' - interval '1 minute')::date,
              due_time=date_trunc('minute',clock_timestamp() at time zone 'Asia/Ho_Chi_Minh' - interval '1 minute')::time where id=?
              """,id);em.clear();
        assertEquals("COMPLETED",gameReportRow(id).path("reason").asText());
        finish(id,"close");
        assertEquals("COMPLETED",gameReportRow(id).path("reason").asText());
        assertEquals(completed.get("submittedAt"),gameReportRow(id).get("submittedAt"));
        finish(quiz,"cancel");
        act(room()+"/export",Map.of());var csv=new String(download(),java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(csv.contains("Tự nộp khi đến hạn"));
    }

    @Test void progressIncludesUpcomingReplacementWithoutCountingAnotherQuiz() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        confirmIncident(quiz,Map.of());act(work(quiz)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        jdbc.update("""
              update quizzes set due=(clock_timestamp() at time zone 'Asia/Ho_Chi_Minh' + interval '1 hour')::date,
              due_time=date_trunc('minute',clock_timestamp() at time zone 'Asia/Ho_Chi_Minh' + interval '1 hour')::time where id=?
              """,quiz);em.clear();
        var summary=instruct(get("/api/instructor/student-results?classId="+classroom)).at("/students/0");
        var enrollment=jdbc.queryForObject("select id from enrollments where class_id=? and user_id=?",String.class,classroom,user);
        var detail=instruct(get(room()+"/students/"+enrollment+"/progress")).at("/quizzes/0");
        assertTrue(summary.hasNonNull("nextQuizDueAt"));
        assertTrue(detail.path("replacement").asBoolean());
        assertTrue(detail.path("completed").asBoolean());
        assertEquals("DUE_SOON",detail.path("timing").asText());
        assertFalse(rowById(book().path("works"),quiz).path("canClose").asBoolean());
    }

    @Test void unresolvedMakeupReceiptCannotContributeAnOfficialQuizGrade() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a")));
        finish(quiz,"close");confirmIncident(quiz,Map.of());
        act(work(quiz)+"/makeup",Map.of("reason","QA","due","2099-02-01","recipientUserIds",List.of(user)));
        String child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        path="/api/learner/assignments/"+child;
        var second=start("first");
        var data=new LinkedHashMap<String,Object>(answers(second,1,"a","c"));
        data.put("answers",List.of(Map.of("questionId","multi","selectedOptionIds",List.of("a","c")),
             Map.of("questionId","single","selectedOptionIds",List.of("b"))));
        var original=learn(body(post(path+"/attempts"),data));
        confirmIncident(child,Map.of());
        act(work(child)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA"));
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        em.flush();em.clear();
        assertEquals(100,gameReportRow(quiz).path("score").asInt());
        jdbc.update("""
            update quiz_attempts set result=(result::jsonb || '{"score":0,"scorePercent":0,"earnedPoints":0}'::jsonb)::text,score=0 where id=?
            """,original.path("id").asText());
        finish(child,"close");
        var root=gameReportRow(quiz);
        assertEquals("VERIFYING",root.path("reason").asText());
        assertEquals(child,root.path("verifyingMakeupId").asText());
        assertTrue(root.path("score").isNull());
        assertTrue(book().path("quizAverage").isNull());
        var learner=learn(get("/api/learner/assignments/"+quiz));
        assertEquals("VERIFYING",learner.path("reason").asText());
        assertFalse(learner.hasNonNull("score"));
        reject(work(quiz)+"/incident",Map.of("recipientUserIds",List.of(user),"reason","QA","status","VERIFYING"));
        reject(room()+"/export",Map.of());
        incident(child,"CONFIRMED",Map.of());
        incident(child,"FINAL_LOSS",Map.of());
        assertEquals(200.0/3,gameReportRow(quiz).path("score").asDouble(),0.001);
        act(room()+"/export",Map.of());
    }

    @Test void periodicAccessReturnsEffectiveTimeForTheSameBoard() throws Exception {
        String id=deliverGame();
        var play=issue(id,"A",1).param("clientRequestId",UUID.randomUUID().toString());
        var original=read(play);
        String deck=original.path("clientAttemptId").asText();
        em.flush();em.clear();
        jdbc.update("update game_challenges set issued_at=clock_timestamp()-interval '320 seconds' where id=?",deck);
        jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select 'lesson:bubble',issued_at + interval '255 seconds', issued_at + interval '315 seconds' from game_challenges where id=?
            """,deck);
        var check=learn(get("/api/game/me/assignment-lesson-access").param("assignmentId",id)
            .param("lessonId","bubble").param("stage","1").param("timing","true").param("clientAttemptId",deck).header("X-Classroom-Device","A"));
        long elapsed=check.path("elapsedSinceIssueMs").asLong(-1);
        assertTrue(elapsed>=260000 && elapsed<270000, "Effective elapsed ms "+elapsed);
        assertEquals(60000L,check.path("rawElapsedSinceIssueMs").asLong(-1)-elapsed);
        var resumed=read(play);
        assertEquals(deck,resumed.path("clientAttemptId").asText());
        assertEquals(elapsed,resumed.path("elapsedSinceIssueMs").asLong(),2000);
    }

    @Test void retryOfReplacedBoardCannotSubmitAnotherDevicesNewRound() throws Exception {
        var id=deliverGame();
        String client=UUID.randomUUID().toString();
        read(issue(id,"A",1).param("clientRequestId",client));
        jdbc.update("update assignments set due='2020-01-01' where id=?",id);em.clear();
        confirmIncident(id,Map.of("bubble",List.of(1)));
        act(work(id)+"/replacement",Map.of("recipientUserIds",List.of(user),"reason","QA","due","2099-01-01","stages",Map.of("bubble",List.of(1))));
        var second=read(issue(id,"B",1).param("clientRequestId",UUID.randomUUID().toString()));
        mvc.perform(issue(id,"A",1).param("clientRequestId",client)).andExpect(status().isConflict());
        assertTrue(gameReportRow(id).path("canPlay").asBoolean());
        read(get("/api/game/me/assignment-lesson-access").param("assignmentId",id)
                .param("lessonId","bubble").param("stage","1").param("timing","true")
                .param("clientAttemptId",second.path("clientAttemptId").asText())
                .header("X-Classroom-Device","B").header("Authorization",token));
        mvc.perform(issue(id,"A",1).param("clientRequestId",UUID.randomUUID().toString()))
                .andExpect(status().isConflict());
        assertEquals("DEVICE_CHANGED",gameReportRow(id).path("reason").asText());
    }

    private void stageLog(String id, String key, int stage, int wrong) throws Exception {
        var metadata=json.writeValueAsString(Map.of("source","classroom","mode","play","assignmentId",id,"difficulty",stage==1?"easy":"hard"));
        jdbc.update("""
            insert into learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,event_count)
            values (?,?,'bubble',?,clock_timestamp()-interval '1 minute' + (? * interval '1 second'),'completed',?)
            """,user,key,metadata,stage,wrong+1);
        for (int i=1;i<=wrong+1;i++) {
            jdbc.update("""
                insert into learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation)
                values (?,?,?,?,?,clock_timestamp(),'{}',?)
                """,user,key,i,UUID.randomUUID().toString(),i<=wrong?"move":"completed",i<=wrong?"{\"firstResponse\":true,\"correct\":false}":"{}");
        }
    }
    @Test void bubbleFeedbackUsesLatestAttemptForEachIssuedStage() throws Exception {
        var id=deliverGame();var url="/api/learner/assignments/"+id+"/challenge-feedback";
        var first=read(issue(id,"A",1));stageReceipt(id,"bubble",1,800);
        stageLog(id,first.path("clientAttemptId").asText(),1,2);
        assertEquals(2,learn(get(url)).at("/lessons/0/incorrectFirstResponses").asInt());
        var second=read(issue(id,"A",3));stageReceipt(id,"bubble",3,900);
        stageLog(id,second.path("clientAttemptId").asText(),3,1);
        var after=learn(get(url));
        var stats=instruct(get(room()+"/assignments/"+id+"/results/statistics"));
        assertEquals(3,after.at("/lessons/0/incorrectFirstResponses").asInt());
        assertEquals(3,stats.path("verifiedErrors").asInt());
        assertEquals(85,gameReportRow(id).path("score").asDouble());
        var replay=read(issue(id,"A",1));
        stageLog(id,replay.path("clientAttemptId").asText(),1,0);
        assertEquals(1,learn(get(url)).at("/lessons/0/incorrectFirstResponses").asInt());
    }

    @Test void publicationAndWithdrawalPreserveAnExistingMakeupAndItsDeadline() throws Exception {
        learn(body(post(path+"/attempts"),answers(start("first"),1,"a","c")));
        finish(quiz,"close");
        confirmIncident(quiz,Map.of());
        act(work(quiz)+"/makeup",Map.of("reason","Sự cố","due","2099-02-01","recipientUserIds",List.of(user)));
        var child=jdbc.queryForObject("select id from classroom_work where parent_id=?",String.class,quiz);
        var makeup="/api/learner/assignments/"+child;
        var due=learn(get(makeup)).path("dueAt");
        assertFalse(due.isMissingNode());
        for (boolean publish : List.of(true,false)) {
            instruct(body(put("/api/instructor/quizzes/"+quiz+"/answers"),Map.of("published",publish)));
            assertEquals(publish,!learn(get(path)).path("questions").isEmpty());
            var pending=learn(get(makeup));
            assertTrue(pending.path("canPlay").asBoolean());
            assertEquals(due,pending.path("dueAt"));
        }
    }

    private Map<String,Object> mark(int sequence,String kind,int ms) {
        return new LinkedHashMap<>(Map.of("eventId",UUID.randomUUID(),"sequence",sequence,"kind",kind,
           "elapsedMs",ms,"occurredAt",Instant.parse("2026-12-01T10:00:00Z").plusMillis(ms)));
    }
    private void checkRoundClock(int active,int elapsed,int serverScore,int expectedScore,int expectedSeconds) throws Exception {
        checkRoundClock(active,elapsed,serverScore,expectedScore,expectedSeconds,null,0,elapsed == 91000 ? 60 : 0,false);
    }

    // Offset issuance rather than sleeping. Each trial has its own board and classroom-scoped maintenance.
    private Map<String,Object> timedLog(int active,int elapsed,int serverScore,Integer raw,int lagMs,int pauseSeconds) throws Exception {
        var work=instruct(body(post("/api/instructor/assignments"),Map.of("classId",classroom,"title","Timer "+UUID.randomUUID(),
                "description","","status","Active","due","2099-02-01","lessonIds",List.of("selection"))));
        String id=work.path("id").asText();em.flush();em.clear();
        var board=learn(post("/api/game/me/sort-challenges").param("assignmentId",id)
                .param("lessonId","selection").header("X-Classroom-Device","A"));
        String key=board.get("clientAttemptId").asText();
        em.flush();em.clear();
        var snapshot=Map.of("input",List.of(2,1,3,4,5),"sortOrder","ascending");
        jdbc.update("update game_challenges set input_json=?,issued_at=clock_timestamp()- (? * interval '1 millisecond'),time_limit_seconds=300 where id=?",json.writeValueAsString(snapshot),(raw==null ? elapsed : raw)+lagMs,key);
        if (pauseSeconds == 60) jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select 'lesson:selection',issued_at+interval '25 seconds',issued_at+interval '85 seconds' from game_challenges where id=?
            union all
            select 'platform',issued_at+interval '30 seconds',issued_at+interval '50 seconds' from game_challenges where id=?
            """,key,key);
        if (pauseSeconds == 5) jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select 'class:' || ?,issued_at+interval '25 seconds',issued_at+interval '30 seconds'
            from game_challenges where id=?
            """,classroom,key);
        if (lagMs >= 10000 && elapsed == 60000) jdbc.update("""
            insert into classroom_pauses(scope,started_at,ended_at)
            select 'class:' || ?,issued_at+interval '61 seconds',issued_at+interval '69 seconds'
            from game_challenges where id=?
            """,classroom,key);
        em.clear();
        var start=mark(1,"started",0);start.put("inputSnapshot",snapshot);
        var pause=mark(2,"pause",20000);pause.put("reason","hidden");
        var resume=mark(3,"resume",elapsed-1000);resume.put("reason","settings");
        var select=mark(4,"action",elapsed);
        select.putAll(Map.of("action","select","index",1,"target",0,"clientOutcome","accepted","details",Map.of("target",0,"drag",true)));
        var last=mark(5,"completed",elapsed);last.put("clientTimeScore",serverScore);last.put("details",Map.of("activePlayMs",active));
        if (raw != null) last.put("rawElapsedSinceIssueMs",raw);
        var log=new LinkedHashMap<String,Object>(Map.of("schemaVersion",1,"engineVersion","gameplay-v1","lessonId","selection","mode","play",
                "source","classroom","assignmentId",id,"difficulty",board.get("difficulty").asText(),
                "stage",1,"startedAt","2026-12-01T10:00:00Z","events",List.of(start,pause,resume,select,last)));
        log.put("timingRulesVersion",1);log.put("serverChallengeId",key);log.put("inputSnapshot",snapshot);
        return log;
    }

    private void checkRoundClock(int active,int elapsed,int serverScore,int expectedScore,int expectedSeconds,
                                 Integer raw,int lagMs,int pauseSeconds,boolean bundled) throws Exception {
        var log=timedLog(active,elapsed,serverScore,raw,lagMs,pauseSeconds);
        String key=(String)log.get("serverChallengeId"), id=(String)log.get("assignmentId");
        if (bundled) log.put("completion",Map.of("actions",List.of(Map.of("action","select","index",1))));
        var uploaded=mvc.perform(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                .header("Authorization",token).header("X-Classroom-Device","A")).andReturn().getResponse();
        em.flush();em.clear();
        var proof=Map.of("clientAttemptId",key,"lessonId","selection","stage",1,"assignmentId",id,
            "actions",List.of(Map.of("action","select","index",1)));
        if (bundled) {
            assertEquals(200,uploaded.getStatus());
            assertEquals(1,jdbc.queryForObject("select count(*) from accepted_attempts where client_attempt_id=? and receipt_recorded",Integer.class,key));
            assertEquals(1,jdbc.queryForObject("""
                select count(*) from player_achievements
                where user_id=? and client_attempt_id=? and achievement_id='assignment-first'
                """,Integer.class,user,key));
            jdbc.update("update assignments set due='2020-01-01' where id=?",id);
            em.clear();
            learn(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                    .header("X-Classroom-Device","A"));
        }
        var completed=mvc.perform(body(post("/api/game/me/completions"),proof)
                .header("Authorization",token).header("X-Classroom-Device","A")).andReturn().getResponse();
        em.flush();em.clear();
        assertEquals(200,uploaded.getStatus());
        assertEquals(200,completed.getStatus());
        assertEquals(expectedScore,json.readTree(completed.getContentAsByteArray()).at("/attemptScore/timeScore").asInt());
        assertEquals(expectedScore/10.0,gameReportRow(id).path("score").asDouble());
        var stats=instruct(get(room()+"/assignments/"+id+"/results/statistics"));
        assertEquals(expectedSeconds,stats.path("totalDurationSeconds").asDouble());
        assertEquals(expectedSeconds,stats.path("averageDurationSeconds").asDouble());
        assertEquals(1,jdbc.queryForObject("select count(*) from accepted_attempts where client_attempt_id=? and receipt_recorded",Integer.class,key));
        if (bundled) assertEquals(1,jdbc.queryForObject("select count(*) from classroom_notices where work_id=? and kind='SET_COMPLETED'",Integer.class,id));
    }

    @Test void missedPauseDoesNotBecomePlayingTimeDuringTransport() throws Exception {
        checkRoundClock(91000,91000,696,713,86,null,5500,5,false);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {20000,120000})
    void refusesCompletionBeforeRecordedMoveOrAfterServerReceipt(int raw) throws Exception {
        var log=timedLog(20000,60000,933,raw,65000-raw,0);
        log.put("completion",Map.of("actions",List.of(Map.of("action","select","index",1))));
        rejectsTimedLog(log);
    }

    @Test void invalidBundledProofDoesNotCreateAReceipt() throws Exception {
        var log=timedLog(60000,60000,800,60000,5000,0);
        log.put("completion",Map.of("actions",List.of(Map.of("action","select","index",4))));
        rejectsTimedLog(log);
    }

    @Test void pauseAndDiskWriteAfterWinningMoveDoNotExtendPlay() throws Exception {
        var log=timedLog(60000,60000,800,60000,9500,0);
        String key=(String)log.get("serverChallengeId");
        var events=(List<?>)log.get("events");
        var paused=mark(5,"pause",64000); paused.put("reason","hidden");
        var resumed=mark(6,"resume",67000); resumed.put("reason","settings");
        var end=mark(7,"completed",69000);
        end.putAll(Map.of("details",Map.of("activePlayMs",60000),"clientTimeScore",800,"rawElapsedSinceIssueMs",60000));
        log.put("events",List.of(events.get(0),events.get(1),events.get(2),events.get(3),paused,resumed,end));
        log.put("completion",Map.of("actions",List.of(Map.of("action","select","index",1))));
        learn(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                .header("X-Classroom-Device","A"));
        assertEquals(800,jdbc.queryForObject("select time_score from accepted_attempts where client_attempt_id=?",Integer.class,key));
    }

    @Test void completedLogAloneCannotBackdateAProofAfterTheBoardLimit() throws Exception {
        var log=timedLog(60000,60000,800,60000,5000,0);
        String key=(String)log.get("serverChallengeId");
        learn(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                .header("X-Classroom-Device","A"));
        em.flush();em.clear();
        assertEquals(800,jdbc.queryForObject("select time_score from game_stage_scores where client_attempt_id=?",Integer.class,key));
        jdbc.update("update game_challenges set issued_at=clock_timestamp()-interval '301 seconds' where id=?",key);
        var proof=Map.of("clientAttemptId",key,"lessonId","selection","stage",1,"assignmentId",log.get("assignmentId"),
                "actions",List.of(Map.of("action","select","index",1)));
        mvc.perform(body(post("/api/game/me/completions"),proof).header("Authorization",token)
                .header("X-Classroom-Device","A")).andExpect(status().isBadRequest());
        assertEquals(0,jdbc.queryForObject("select count(*) from accepted_attempts where client_attempt_id=?",Integer.class,key));
    }

    private void rejectsTimedLog(Map<String,Object> log) throws Exception {
        String key=(String)log.get("serverChallengeId");
        mvc.perform(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                .header("Authorization",token).header("X-Classroom-Device","A")).andExpect(status().isBadRequest());
        assertEquals(0,jdbc.queryForObject("select count(*) from accepted_attempts where client_attempt_id=?",Integer.class,key));
    }

    @Test void activeTimeAlreadyDeductedOnResumeUsesTheRawBoardClockOnce() throws Exception {
        checkRoundClock(31000,31000,896,896,31,91000,5500,60,false);
    }

    @Test void oldRestoredJournalWithVerifiedNetOffsetDoesNotDeductMaintenanceTwice() throws Exception {
        var log=timedLog(31000,31000,896,null,65500,60);
        String key=(String)log.get("serverChallengeId");
        // The restored board starts with a net offset, while the original journal still
        // spans 91 seconds. The 60-second difference must match the server outage.
        log.put("startedAt","2026-12-01T09:59:00Z");
        log.put("completion",Map.of("actions",List.of(Map.of("action","select","index",1))));
        learn(body(put("/api/game/me/learning-attempts/{id}",key).param("format","gameplay-v1"),log)
                .header("X-Classroom-Device","A"));
        assertEquals(896,jdbc.queryForObject("select time_score from accepted_attempts where client_attempt_id=?",Integer.class,key));
    }

    @Test void fullProofAtUploadSurvivesADeadlineBeforeTheReceiptIsFetched() throws Exception {
        checkRoundClock(91000,91000,696,713,86,91000,5500,5,true);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0,1000,5000,10000,30000})
    void transportAndMaintenanceAfterLastActionDoNotAffectScore(int lag) throws Exception {
        checkRoundClock(60000,60000,800,800,60,60000,lag,0,false);
    }

    @Test void hiddenRoundCountsPersonalAbsenceEvenIfBoardPollWasLate() throws Exception {
        checkRoundClock(20000,111000,933,630,111);
        checkRoundClock(111000,111000,630,630,111);
    }

    @Test void verifiedMaintenanceIsDeductedOnceForBothScoreAndStatistics() throws Exception {
        checkRoundClock(31000,91000,896,896,31);
    }

    @Test void missedMaintenancePollDoesNotChargeDowntime() throws Exception {
        checkRoundClock(91000,91000,696,896,31);
    }

    @Test void lateBoardPollOnlyExcludesVerifiedMaintenance() throws Exception {
        checkRoundClock(20000,91000,933,896,31);
    }
}

