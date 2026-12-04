package edu.algoventure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.domain.game.*;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.GuestBubbleTrialRequest;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.service.GuestBubbleTransferService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TopicEntryEveryLessonIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;
    @Autowired GuestBubbleTransferService guestBubble;
    private String token;
    private String lesson;
    private GameDifficulty difficulty = GameDifficulty.EASY;

    record Board(String id, String difficulty, JsonNode snapshot, List<GameplayActionRequest> moves, JsonNode issued) {}

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"bubble","selection","insertion","merge","quick","linear","binary","matrix","matrix-transpose",
            "matrix-spiral","matrix-bfs","matrix-dfs","linked-list","linked-traversal","linked-search","linked-insertion",
            "linked-deletion","linked-reversal","stack-push","stack-pop","stack-peek","stack-mixed","queue-enqueue",
            "queue-dequeue","queue-peek","queue-mixed","tree-basics","tree-dfs","tree-bfs","bst-search","bst-insert",
            "bst-delete","graph-basics","bfs","dfs","dijkstra"})
    void onlyFirstVerifiedPersonalEasyReleasesAnEligibleSuccessor(String id, TestReporter report) throws Exception {
        String user=registerFor(id);
        var left = issue();
        var expired = issue();
        var win = issue();
        var replay = issue(); // Matrix normally advances the next issue to stage 2 after the receipt.
        assertTrue(state().path("unlockedTopicIds").isEmpty());
        var abandoned = upload(left, false);
        assertEquals("abandoned",abandoned.path("status").asText());
        assertFalse(abandoned.has("newlyUnlockedTopicId"));
        assertTrue(state().path("unlockedTopicIds").isEmpty());
        // Simulate the timer expiring without making the test wait a full game.
        jdbc.update("update game_challenges set issued_at=clock_timestamp()-(time_limit_seconds+1)*interval '1 second' where id=?",expired.id());
        entities.clear();
        var timeout=upload(expired,"timed_out");
        assertEquals("timed_out",timeout.path("status").asText());
        assertFalse(timeout.has("newlyUnlockedTopicId"));
        assertTrue(state().path("unlockedTopicIds").isEmpty());
        assertEquals("issued_timeout_replay",evidence(user,expired));
        int index = TOPICS.getFirst().indexOf(id);
        String target = index >= 0 && index + 1 < TOPICS.getFirst().size() ? TOPICS.getFirst().get(index+1) : null;
        var ack = upload(win, true);
        assertEquals("completed",ack.path("status").asText());
        if (LessonConfiguration.hasDifficultyPresets(id)) {
            assertEquals("issued_completion_replay",evidence(user,win));
            assertEquals(target,ack.path("newlyUnlockedLessonId").asText(null));
        }
        var first = complete(win);
        assertEquals(target,first.path("newlyUnlockedLessonId").asText(null));
        assertTrue(state().path("unlockedTopicIds").isEmpty());
        assertEquals(json.createArrayNode().add(id), state().path("mapEasyPassedLessonIds"));
        assertEquals(target,complete(win).path("newlyUnlockedLessonId").asText(null));
        assertEquals("completed",upload(replay, true).path("status").asText());
        var second = complete(replay);
        assertFalse(second.has("newlyUnlockedTopicId"));
        assertFalse(second.has("newlyUnlockedLessonId"));
        assertEquals(first.path("unlockedTopicIds"),second.path("unlockedTopicIds"));
        report.publishEntry(Map.of("lesson",lesson,"quit",abandoned.path("status").asText(),"loss",evidence(user,expired),
                "win",ack.path("status").asText(),"firstLesson",first.path("newlyUnlockedLessonId").asText("none"),
                "replayTopic",second.path("newlyUnlockedTopicId").asText("none")));
    }

    private static final List<List<String>> TOPICS = List.of(
            List.of("bubble","selection","insertion","merge","quick","linear","binary","matrix","matrix-transpose","matrix-spiral","matrix-bfs","matrix-dfs"),
            List.of("linked-list","linked-traversal","linked-search","linked-insertion","linked-deletion","linked-reversal"),
            List.of("stack-push","stack-pop","stack-peek","stack-mixed"),
            List.of("queue-enqueue","queue-dequeue","queue-peek","queue-mixed"),
            List.of("tree-basics","tree-dfs","tree-bfs","bst-search","bst-insert","bst-delete"),
            List.of("graph-basics","bfs","dfs","dijkstra"));
    private static final List<String> TOPIC_IDS = List.of("array","linked","stack","queue","tree","graph");

    private static Stream<String> currentLessons() {
        return TOPICS.stream().flatMap(Collection::stream);
    }

    @ParameterizedTest(name = "{0}: publication preserves recorded progress")
    @MethodSource("currentLessons")
    void adminPublicationBlocksNewChallengesWithoutDeletingRecordedProgress(String id) throws Exception {
        String user = registerFor(id);
        var admin = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                .contentType("application/json").content(json.writeValueAsBytes(Map.of(
                        "email", "admin@algoventure.edu", "password", "Admin@Test123"))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        var win = issue();
        upload(win, true);
        complete(win);
        entities.flush();
        entities.clear();
        var recorded = state();
        var scores = jdbc.queryForList("select * from game_stage_scores where user_id=? order by client_attempt_id,stage", user);
        var awards = jdbc.queryForList("select * from completion_records where user_id=? order by lesson_id,stage,id", user);
        int challenges = jdbc.queryForObject("select count(*) from game_challenges where user_id=?", Integer.class, user);

        setPublication(admin, "Unpublished");
        var unpublished = state();
        var rule = Stream.of(json.treeToValue(unpublished.path("lessonRules"), JsonNode[].class))
                .filter(row -> id.equals(row.path("id").asText())).findFirst().orElseThrow();
        assertFalse(rule.path("published").asBoolean());
        unpublished.path("unlockedLessonIds").forEach(unlocked -> assertNotEquals(id, unlocked.asText()));
        response(challengeRequest(challengeFamily()), 404);
        assertEquals(challenges, jdbc.queryForObject("select count(*) from game_challenges where user_id=?", Integer.class, user));
        assertEquals(recorded.path("completed"), unpublished.path("completed"));
        assertEquals(recorded.path("lessonProgress"), unpublished.path("lessonProgress"));
        assertEquals(recorded.path("profile").path("history"), unpublished.path("profile").path("history"));
        assertEquals(scores, jdbc.queryForList("select * from game_stage_scores where user_id=? order by client_attempt_id,stage", user));
        assertEquals(awards, jdbc.queryForList("select * from completion_records where user_id=? order by lesson_id,stage,id", user));

        setPublication(admin, "Publish");
        response(challengeRequest(challengeFamily()), 201);
        assertEquals(recorded.path("lessonProgress"), state().path("lessonProgress"));
    }

    private void setPublication(MockHttpSession admin, String publication) throws Exception {
        var config = json.readTree(jdbc.queryForObject("select config from algorithms where id=?", String.class, lesson));
        mvc.perform(put("/api/admin/algorithms/" + lesson).session(admin).with(csrf())
                .contentType("application/json").content(json.writeValueAsBytes(Map.of(
                        "difficulty", "Easy", "status", publication, "config", config))))
                .andExpect(status().isOk());
        entities.flush();
        entities.clear();
    }

    @Test void everyEasyOpensTheNextLessonAndOnlyAnEntireTopicOpensTheNextEntry() throws Exception {
        registerFor("bubble");
        assertEquals(json.createArrayNode().add("bubble"),state().path("unlockedLessonIds"));
        var passed = json.createArrayNode();
        var available = json.createArrayNode().add("bubble");
        var topics = json.createArrayNode();
        for (int t=0;t<TOPICS.size();t++) {
            var group=TOPICS.get(t);
            for (int i=0;i<group.size();i++) {
                lesson=group.get(i);
                String nextTopic=i==group.size()-1 && t+1<TOPICS.size()?TOPIC_IDS.get(t+1):null;
                String next=i+1<group.size()?group.get(i+1):nextTopic!=null?TOPICS.get(t+1).getFirst():null;
                var board=issue();
                assertEquals("completed",upload(board,true).path("status").asText());
                var result=complete(board);
                passed.add(lesson);
                if (next!=null) available.add(next);
                if (nextTopic!=null) topics.add(nextTopic);
                assertEquals(next,result.path("newlyUnlockedLessonId").asText(null),lesson);
                assertEquals(nextTopic,result.path("newlyUnlockedTopicId").asText(null),lesson);
                assertEquals(available,result.path("unlockedLessonIds"),lesson);
                assertEquals(topics,result.path("unlockedTopicIds"),lesson);
                assertEquals(passed,state().path("mapEasyPassedLessonIds"),lesson);
            }
        }
    }

    @Test void transferredBubbleEasyOpensSelectionBeforeAnOfficialReplay() throws Exception {
        String user = registerFor("bubble");
        guestBubble.registerTrial(user, new GuestBubbleTrialRequest(UUID.randomUUID(), 1));
        entities.flush();
        assertEquals(json.createArrayNode().add("bubble").add("selection"), state().path("unlockedLessonIds"));

        var bubble = issue();
        assertFalse(upload(bubble, true).has("newlyUnlockedLessonId"));
        assertFalse(complete(bubble).has("newlyUnlockedLessonId"));

        lesson = "selection";
        var selection = issue();
        assertEquals("insertion", upload(selection, true).path("newlyUnlockedLessonId").asText());
        assertEquals("insertion", complete(selection).path("newlyUnlockedLessonId").asText());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void verifiedMediumFillsTheGapInTransferredBubbleProgress(boolean hasCompletionRow) throws Exception {
        String user = registerFor("bubble");
        guestBubble.registerTrial(user, new GuestBubbleTrialRequest(UUID.randomUUID(), 5));
        entities.flush();
        if (!hasCompletionRow) {
            jdbc.update("delete from completion_records where user_id=? and lesson_id='bubble' and assignment_id is null", user);
        }
        jdbc.update("update algorithms set config=jsonb_set(config::jsonb,'{prerequisites}','[\"bubble\"]')::text where id='selection'");
        entities.clear();

        assertTrue(state().path("completed").path("bubble").asBoolean());
        var openLessons = json.createArrayNode().add("bubble").add("selection");
        assertEquals(openLessons, state().path("unlockedLessonIds"));
        difficulty = GameDifficulty.MEDIUM;
        var medium = issue();
        assertEquals(openLessons, upload(medium, true).path("unlockedLessonIds"));
        var receipt = complete(medium);
        assertEquals(openLessons, receipt.path("unlockedLessonIds"));
        var levels = new HashSet<String>();
        receipt.path("bubbleDifficulties").forEach(level -> levels.add(level.asText()));
        assertEquals(Set.of("easy", "medium", "hard"), levels);
        assertEquals(openLessons, state().path("unlockedLessonIds"));
        difficulty = GameDifficulty.HARD;
        issue();
        lesson = "selection";
        difficulty = GameDifficulty.EASY;
        var selection = issue();
        assertEquals("insertion", upload(selection, true).path("newlyUnlockedLessonId").asText());
        assertEquals("insertion", complete(selection).path("newlyUnlockedLessonId").asText());
    }

    @Test void theActualLastMissingEasyOwnsTheTopicEntryEvenWhenPlayedOutOfOrder() throws Exception {
        registerFor("bubble");
        for (var id:TOPICS.getFirst()) {
            if (id.equals("quick")) continue;
            lesson=id;
            var board=issue();
            upload(board,true);
            var result=complete(board);
            assertTrue(result.path("unlockedTopicIds").isEmpty(),lesson);
            assertFalse(result.path("unlockedLessonIds").toString().contains("linked-list"),lesson);
        }
        lesson="quick";
        var last=issue();
        upload(last,true);
        for (int retry=0;retry<2;retry++) {
            var result=complete(last);
            assertEquals("linked",result.path("newlyUnlockedTopicId").asText());
            assertEquals("linked-list",result.path("newlyUnlockedLessonId").asText());
        }
    }

    @Test void mapStarsKeepTheBestVerifiedResultForEachDifficulty() throws Exception {
        String user = registerFor("bubble");
        guestBubble.registerTrial(user, new GuestBubbleTrialRequest(UUID.randomUUID(), 1));
        entities.flush();
        assertTrue(state().path("mapBestStars").path("bubble").isMissingNode());

        var easy = issue();
        assertEquals(3, upload(easy, true).at("/mapBestStars/bubble/1").asInt());
        complete(easy);

        var slow = issue();
        var limit = jdbc.queryForObject("select time_limit_seconds from game_challenges where id=?", Integer.class, slow.id());
        int elapsed = 750 * limit;
        jdbc.update("update game_challenges set issued_at=clock_timestamp()-?*interval '1 millisecond' where id=?", elapsed + 1000, slow.id());
        entities.clear();
        assertEquals(3, upload(slow, "completed", elapsed).at("/mapBestStars/bubble/1").asInt());
        assertEquals(1, complete(slow).at("/attemptScore/stars").asInt());

        difficulty = GameDifficulty.MEDIUM;
        var medium = issue();
        var projected = upload(medium, true).at("/mapBestStars/bubble");
        assertEquals(3, projected.path("1").asInt());
        assertEquals(3, projected.path("2").asInt());
        assertTrue(projected.path("3").isMissingNode());
        assertEquals(projected, state().at("/mapBestStars/bubble"));

        lesson = "selection";
        difficulty = GameDifficulty.EASY;
        var selection = issue();
        var upload = upload(selection, true).path("mapBestStars");
        assertEquals(3, upload.at("/selection/1").asInt());
        assertFalse(upload.has("bubble"));
        assertEquals(upload, complete(selection).path("mapBestStars"));

        var signedInRatings = state().path("mapBestStars");
        assertEquals(projected, signedInRatings.path("bubble"));
        assertEquals(upload.path("selection"), signedInRatings.path("selection"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stack-peek", "queue-peek", "linked-list"})
    void savedMapStarsAreAvailableForStageOne(String id) throws Exception {
        registerFor(id);
        var board = issue();
        String path = "/mapBestStars/" + id + "/1";
        assertEquals(3, upload(board, true).at(path).asInt());
        assertEquals(3, complete(board).at(path).asInt());
        assertEquals(3, state().at(path).asInt());
    }

    @Test void unpublishedLessonsAreSkippedAndAdminPrerequisitesStillApply() throws Exception {
        registerFor("bubble");
        jdbc.update("update algorithms set status='Draft' where id='selection'");
        entities.clear();
        var bubble=issue();
        upload(bubble,true);
        var result=complete(bubble);
        assertEquals("insertion",result.path("newlyUnlockedLessonId").asText());
        assertEquals(json.createArrayNode().add("bubble").add("insertion"),result.path("unlockedLessonIds"));

        jdbc.update("update algorithms set config=jsonb_set(config::jsonb,'{prerequisites}','[\"linear\"]')::text where id='insertion'");
        entities.clear();
        assertEquals(json.createArrayNode().add("bubble"),state().path("unlockedLessonIds"));
        assertFalse(complete(bubble).has("newlyUnlockedLessonId"));
    }

    private String evidence(String user, Board board) {
        entities.flush();
        return jdbc.queryForObject("""
                select evaluation::jsonb#>>'{attemptOutcome,evidence}' from learning_interactions
                where user_id=? and client_attempt_id=? and kind in ('completed','timed_out')
                """,String.class,user,board.id());
    }

    @ParameterizedTest(name = "{0} at Medium and Hard")
    @ValueSource(strings = {"bubble","selection","insertion","merge","quick","linear","binary","stack-mixed",
            "queue-mixed","graph-basics","bfs","dfs","dijkstra"})
    void verifiedNonEasyWinsDoNotGrantAnEasyTopicEntry(String id) throws Exception {
        registerFor(id);
        jdbc.update("update algorithms set difficulty='Hard' where id=?", id);
        entities.clear();
        for (var nonEasy : List.of(GameDifficulty.MEDIUM,GameDifficulty.HARD)) {
            difficulty=nonEasy;
            var board=issue();
            var ack=upload(board,true);
            assertEquals("completed",ack.path("status").asText());
            assertFalse(ack.has("newlyUnlockedTopicId"));
            var levels = ack.path("mapPassedDifficulties").path(id);
            assertTrue(levels.isArray() && Arrays.asList(json.convertValue(levels, String[].class)).contains(nonEasy.value()), id);
            var receipt=complete(board);
            assertTrue(receipt.path("unlockedTopicIds").isEmpty());
            assertFalse(receipt.has("newlyUnlockedTopicId"));
            assertEquals(levels, state().path("mapPassedDifficulties").path(id), id);
            assertTrue(state().path("mapEasyPassedLessonIds").isEmpty(), id);
        }
    }

    private String registerFor(String id) throws Exception {
        lesson=id;
        var account=response(post("/api/game/auth/register").contentType("application/json").content(json.writeValueAsBytes(Map.of(
                "email",UUID.randomUUID()+"@example.test","fullName","Map QA","password","Fixture@12345"))),201);
        token="Bearer "+account.path("token").asText();
        String user=account.path("userId").asText();
        // Bare prerequisite awards enable the requested lesson, without supplying an attempt or topic proof.
        for (var rule : state().path("lessonRules")) if (id.equals(rule.path("id").asText())) {
            for (var required : rule.path("prerequisites")) {
                String prerequisite=required.asText();
                for (int stage=1;stage<=(prerequisite.startsWith("linked-")?3:1);stage++)
                    jdbc.update("insert into completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) values(?,?,?,?,clock_timestamp(),true,false)",
                            UUID.randomUUID().toString(),user,prerequisite,stage);
            }
        }
        return user;
    }

    private JsonNode response(MockHttpServletRequestBuilder req, int expected) throws Exception {
        if (token != null) req.header("Authorization",token);
        var result = mvc.perform(req).andReturn().getResponse();
        assertEquals(expected,result.getStatus(),result.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        return json.readTree(result.getContentAsByteArray());
    }
    private JsonNode state() throws Exception { return response(get("/api/game/me/state"),200); }
    private JsonNode complete(Board board) throws Exception {
        var request = Map.of("lessonId",lesson,"clientAttemptId",board.id(),"stage",1,"actions",board.moves());
        return response(post("/api/game/me/completions").contentType("application/json").content(json.writeValueAsBytes(request)),200);
    }

    private String challengeFamily() {
        return lesson.equals("bubble") ? "bubble" : SortTrace.supports(lesson) ? "sort" :
                lesson.startsWith("linked-") ? "linked-route" : lesson.startsWith("stack-") || lesson.startsWith("queue-") ? "collection" :
                GraphTrace.supports(lesson) ? "graph" : lesson.equals("linear") || lesson.equals("binary") ? "search" : "map-course";
    }

    private MockHttpServletRequestBuilder challengeRequest(String family) {
        var req = post("/api/game/me/"+family+"-challenges").param("lessonId",lesson);
        switch (family) {
            case "linked-route" -> req.param("stage","1").param("randomInput","true");
            case "graph" -> req.param("client","unity").param("level",Integer.toString(difficulty.ordinal())).param("randomInput","true");
            case "map-course" -> req.param("stage","1");
            default -> req.param("difficulty",difficulty.value());
        }
        return req;
    }

    private Board issue() throws Exception {
        String family = challengeFamily();
        var issued = response(challengeRequest(family),201);
        entities.flush(); // Mimic the completed issuing HTTP transaction, including generated database timestamps.
        String id = issued.path("clientAttemptId").asText();
        List<Integer> values = integers(issued.path("input"));
        var actions = new ArrayList<GameplayActionRequest>();
        JsonNode snapshot = null;
        String difficulty = this.difficulty.value();
        switch (family) {
            case "sort" -> actions.addAll(sort(values,issued.path("sortOrder").asText()));
            case "search" -> actions.addAll(search(values,issued.path("target").asInt()));
            case "linked-route" -> actions.addAll(linked(issued,values));
            case "collection" -> actions.addAll(collection(values, issued));
            case "graph" -> actions.addAll(graph(issued.path("graph")));
            case "map-course" -> {
                assertEquals(1,issued.path("mapStage").asInt());
                if (MatrixTrace.supports(lesson)) {
                    snapshot = issued.path("boards").get(0);
                    actions.addAll(matrix(snapshot));
                } else {
                    difficulty = "hard"; // The shared Tree course envelope denotes the three-stage plan.
                    var rounds = issued.path("rounds");
                    var tree = json.createObjectNode().put("roundIndex",0);
                    tree.set("rounds",rounds);
                    if (TreeTraversalTrace.supports(lesson)) {
                        tree.put("breadthFirst",lesson.equals("tree-bfs")).put("flexibleWithinLevel",false);
                        var sizes = tree.putArray("sizes");
                        rounds.forEach(round -> sizes.add(round.path("nodes").size()));
                        var plan = json.treeToValue(tree,TreeTraversalTrace.Board.class);
                        actions.addAll(TreeTraversalTrace.roundActions(plan,0));
                    } else actions.addAll(treeWork(rounds.get(0)));
                    snapshot = tree;
                }
            }
        }
        return new Board(id,difficulty,snapshot,actions,issued);
    }

    private JsonNode upload(Board board, boolean won) throws Exception {
        return upload(board,won?"completed":"abandoned");
    }

    private JsonNode upload(Board board, String outcome) throws Exception {
        return upload(board, outcome, null);
    }

    private JsonNode upload(Board board, String outcome, Integer bubbleWinElapsed) throws Exception {
        boolean won=outcome.equals("completed");
        String now = Instant.now().toString();
        var events = json.createArrayNode();
        var log = json.createObjectNode().put("schemaVersion",1).put("lessonId",lesson).put("mode","play")
                .put("source","map").put("difficulty",board.difficulty()).put("startedAt",now).put("timingRulesVersion",1);
        var url = "/api/game/me/learning-attempts/"+board.id();
        boolean bubble = lesson.equals("bubble");
        if (bubble) {
            var values = integers(board.issued().path("input"));
            String order = board.issued().path("sortOrder").asText();
            log.put("engineVersion","bubble-v1").put("sortOrder",order).set("input",board.issued().path("input"));
            if (won) {
                var trace = new BubbleTrace(values,order);
                while (!trace.done()) {
                    int item = trace.items().get(trace.pair()).getId(), target = trace.pair()+1;
                    event(events,now,"move").put("inputMethod","keyboard").put("itemId",item).put("targetIndex",target)
                            .set("before",json.valueToTree(trace.snapshot()));
                    trace.move(item,target);
                }
            }
        } else {
            url += "?format=gameplay-v1";
            log.put("engineVersion","gameplay-v1").put("stage",1).put("serverChallengeId",board.id());
            var started = event(events,now,"started");
            if (board.snapshot()!=null) {
                started.set("inputSnapshot",board.snapshot());
                log.set("inputSnapshot",board.snapshot());
            }
            if (won) for (var a : board.moves()) {
                var row = event(events,now,"action").put("action",a.action()).put("index",a.index());
                if (a.target()!=null) row.put("target",a.target());
            }
        }
        var end = event(events,now,outcome);
        if (outcome.equals("timed_out")) {
            int duration=jdbc.queryForObject("select time_limit_seconds*1000 from game_challenges where id=?",Integer.class,board.id());
            end.put("elapsedMs",duration).put("reason","timeout");
            if (!bubble) end.putObject("details").put("activePlayMs",duration);
        } else if (!won) end.put("reason","leave");
        else if (!bubble) end.putObject("details").put("activePlayMs",events.size()*2);
        else if (bubbleWinElapsed != null) end.put("elapsedMs", bubbleWinElapsed);
        log.set("events",events);
        return response(put(url).contentType("application/json").content(json.writeValueAsBytes(log)),200);
    }

    private ObjectNode event(ArrayNode events,String now,String kind) {
        int n = events.size()+1;
        return events.addObject().put("sequence",n).put("eventId",UUID.randomUUID().toString()).put("occurredAt",now)
                .put("elapsedMs",n*2).put("kind",kind);
    }
    private static List<Integer> integers(JsonNode array) {
        var values = new ArrayList<Integer>();
        array.forEach(value -> values.add(value.asInt()));
        return values;
    }
    private static GameplayActionRequest a(String kind,int i) { return new GameplayActionRequest(kind,i); }
    private static GameplayActionRequest a(String kind,int i,int target) { return new GameplayActionRequest(kind,i,target); }

    private List<GameplayActionRequest> sort(List<Integer> values, String order) {
        var choices = new ArrayList<GameplayActionRequest>();
        int n = values.size();
        for (int card=0;card<n;card++) {
            for (String kind : List.of("select","lift","shift","insert","pivot","small","equal","large"))
                choices.add(a(kind,card));
            if (lesson.equals("merge")) for (int group=0;group<2*n-1;group++) {
                choices.add(a("split",card,group));
                choices.add(a("merge",card,group));
            }
        }
        return legalSequence(choices,path -> SortTrace.validatePrefix(lesson,values,path,order),
                path -> SortTrace.verifies(lesson,values,path,order));
    }

    private static List<GameplayActionRequest> legalSequence(List<GameplayActionRequest> choices,
            Predicate<List<GameplayActionRequest>> valid, Predicate<List<GameplayActionRequest>> finished) {
        var path = new ArrayList<GameplayActionRequest>();
        while (!finished.test(path)) {
            assertTrue(path.size()<125,"No terminal state in issued exercise");
            boolean advanced=false;
            for (var choice : choices) {
                path.add(choice);
                if (valid.test(path)) { advanced=true; break; }
                path.removeLast();
            }
            assertTrue(advanced,() -> "No legal next action after "+path);
        }
        return path;
    }

    private List<GameplayActionRequest> search(List<Integer> input, int target) {
        var path = new ArrayList<GameplayActionRequest>();
        if (lesson.equals("linear")) {
            for (int i=0;i<input.size();i++) {
                path.add(a("scan",i));
                if (input.get(i)==target) { path.add(a("claim",i)); break; }
            }
        } else {
            int left=0,right=input.size()-1;
            while (left<=right) {
                int mid=(left+right+1)/2;
                path.add(a("choose-middle",mid));
                if (input.get(mid)==target) break;
                if (input.get(mid)<target) { left=mid+1; path.add(a("move-left",left)); }
                else { right=mid-1; path.add(a("move-right",right)); }
            }
        }
        return path;
    }

    private List<GameplayActionRequest> linked(JsonNode issued, List<Integer> values) {
        var path = new ArrayList<GameplayActionRequest>();
        switch (lesson) {
            case "linked-list" -> IntStream.range(0,6).forEach(i -> path.add(a("discover",i)));
            case "linked-traversal" -> IntStream.range(0,values.size()).forEach(i -> path.add(a("visit",i)));
            case "linked-search" -> {
                int target=values.indexOf(issued.path("target").asInt());
                IntStream.rangeClosed(0,target).forEach(i -> path.add(a("visit",i)));
                path.add(a("claim",target));
            }
            case "linked-insertion" -> {
                int added=issued.path("supply").get(0).asInt();
                path.add(a("place",added,0));
                path.add(a("connect",added,values.getFirst()));
                path.add(a("connect",0,added));
            }
            case "linked-deletion" -> {
                path.add(a("connect",0,values.get(1)));
                path.add(a("discard",values.getFirst()));
            }
            case "linked-reversal" -> {
                path.add(a("head",values.getLast()));
                for (int i=0;i<values.size();i++) path.add(a("link",values.get(i),i==0?0:values.get(i-1)));
            }
            default -> throw new AssertionError(lesson);
        }
        return path;
    }

    private List<GameplayActionRequest> collection(List<Integer> values, JsonNode issued) {
        if (CollectionMixedTrace.supports(lesson)) return CollectionMixedTrace.solution(lesson,difficulty,values);
        String operation=lesson.substring(6);
        boolean stack=lesson.startsWith("stack");
        int n=values.size();
        var path=new ArrayList<GameplayActionRequest>();
        for (int i=0;i<n;i++) {
            int card=stack && !operation.equals("push") ? n-1-i : i;
            path.add(a(operation,card));
            if (operation.equals("peek")) {
                int rules=issued.path("collectionRulesVersion").asInt(CollectionTrace.SINGLE_PEEK_VERSION);
                if (rules==CollectionTrace.SINGLE_PEEK_VERSION) break;
                if (i+1<n || rules==CollectionTrace.DRAIN_PEEK_VERSION) path.add(a(stack?"pop":"dequeue",card));
            }
        }
        return path;
    }

    private List<GameplayActionRequest> graph(JsonNode input) throws Exception {
        var graph=json.treeToValue(input,GraphTrace.Board.class);
        if (!lesson.equals("graph-basics")) {
            var choices=IntStream.range(0,7).mapToObj(i -> a(lesson.equals("dijkstra")?"settle":"visit",i)).toList();
            return legalSequence(choices,path -> GraphTrace.validatePrefix(lesson,graph,path),path -> GraphTrace.verifies(lesson,graph,path));
        }
        var moves=new ArrayList<GameplayActionRequest>();
        var seen=new HashSet<>(Set.of(0));
        while (true) {
            var next=graph.edges().stream().filter(e -> seen.contains(e.from())!=seen.contains(e.to()))
                    .min(Comparator.comparingInt(GraphTrace.Edge::weight));
            if (next.isEmpty()) return moves;
            var road=next.get();
            seen.add(road.from());
            seen.add(road.to());
            moves.add(a("build",road.to()*(road.to()-1)/2+road.from()));
        }
    }

    private List<GameplayActionRequest> matrix(JsonNode board) {
        int rows=board.path("rows").asInt(), cols=board.path("columns").asInt();
        return switch (board.path("phase").asText()) {
            case "locate" -> integers(board.path("targets")).stream().map(cell -> a("select",cell)).toList();
            case "place" -> {
                var holes=integers(board.path("holes"));
                yield IntStream.range(0,holes.size()).mapToObj(i -> a("place",i,holes.get(i))).toList();
            }
            case "traverse" -> board.hasNonNull("graph") ? LearnerIntegrationTest.traverseMatrixGraph(lesson,board,rows*cols,cols)
                    : LearnerIntegrationTest.traverseMatrix(lesson,rows,cols).stream().map(cell -> a("select",cell)).toList();
            default -> throw new AssertionError(board);
        };
    }

    private List<GameplayActionRequest> treeWork(JsonNode source) throws Exception {
        var round=json.treeToValue(source,TreeWorkTrace.Round.class);
        var nodes=new TreeMap<>(round.nodes());
        var moves=new ArrayList<GameplayActionRequest>();
        moves.add(a("round",0));
        if (lesson.equals("tree-basics")) {
            nodes.forEach((slot,value) -> moves.add(a("node",slot,value)));
            return moves;
        }
        for (int task : round.tasks()) {
            int slot=0;
            while (nodes.containsKey(slot)) {
                moves.add(a("visit",slot));
                if (nodes.get(slot)==task) break;
                slot=2*slot+(nodes.get(slot)>task ? 1 : 2);
            }
            if (lesson.equals("bst-insert")) {
                moves.add(a("insert",slot,task));
                nodes.put(slot,task);
            } else if (lesson.equals("bst-delete")) {
                // Stage 1 of deletion asks for a leaf.
                assertFalse(nodes.containsKey(2*slot+1) || nodes.containsKey(2*slot+2));
                moves.add(a("remove",slot));
            }
        }
        return moves;
    }
}
