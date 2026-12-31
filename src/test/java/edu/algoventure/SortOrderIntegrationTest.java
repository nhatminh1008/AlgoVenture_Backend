package edu.algoventure;

import edu.algoventure.enums.GameDifficulty;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.dto.request.*;
import edu.algoventure.enums.*;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest @ActiveProfiles("test") @Transactional @Import(PersistenceFixture.class)
class SortOrderIntegrationTest {
    @Autowired SortChallengeService sorts;
    @Autowired GameService game;
    @Autowired PortalService portal;
    @Autowired AccountService accounts;
    @Autowired AssignmentService assignments;
    @Autowired ClassroomService classrooms;
    @Autowired GameChallengeRepository challenges;
    @Autowired JdbcTemplate jdbc;
    @Autowired PersistenceFixture fixtures;
    @Autowired AdminService administration;
    @Autowired LearningLogService logs;

    @org.junit.jupiter.api.BeforeEach void identifyClassroomDevice() {
        var attrs=(org.springframework.web.context.request.ServletRequestAttributes)
                org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes();
        ((org.springframework.mock.web.MockHttpServletRequest)attrs.getRequest()).addHeader("X-Classroom-Device","test-device");
    }

    private void policy(String lesson, String order) {
        fixtures.update("UPDATE algorithms SET difficulty='Hard',config=jsonb_set(config::jsonb, '{sortOrder}', to_jsonb(cast(? as text)))::text WHERE id=?", order, lesson);
    }
    private UsernamePasswordAuthenticationToken admin() { return new UsernamePasswordAuthenticationToken("admin@algoventure.edu", ""); }

    @Test void selectionOnTheMapIssuesTheDifficultyFromThePublishedLessonRules() {
        var config = new AlgorithmConfigRequest();
        config.setTimeLimit(BigDecimal.valueOf(300));
        config.setTimeLimitsByDifficulty(Map.of("hard", BigDecimal.valueOf(123)));
        config.setPrerequisites(List.of());
        var change = new UpdateAlgorithmRequest("Selection Sort", AlgorithmDifficulty.HARD, AlgorithmStatus.PUBLISHED, config, null);
        administration.configure(admin(), "selection", change);

        var rule = game.lessonRules().stream().filter(item -> "selection".equals(item.getId())).findFirst().orElseThrow();
        var startingDifficulty = GameDifficulty.valueOf(rule.getDifficulty().toUpperCase(Locale.ROOT));
        var issued = sorts.issue(admin(), "selection", null, startingDifficulty);
        assertEquals("hard", issued.difficulty());
        assertEquals(123, issued.timeLimitSeconds());
        var saved = challenges.findById(issued.clientAttemptId()).orElseThrow();
        assertEquals(issued.difficulty(), saved.getDifficulty());
    }

    @Test void adminCanSavePolicyAndDescendingBubbleCanBeLoggedAndCompleted() {
        var row=administration.algorithms().stream().filter(r->r.getId().equals("bubble")).findFirst().orElseThrow();
        var config=new AlgorithmConfigRequest();
        config.setTimeLimit(BigDecimal.valueOf(300)); config.setStarThresholds(List.of(100,200,300));
        config.setHintsAllowed(true); config.setPrerequisites(List.of()); config.setSortOrder("descending");
        var change=new UpdateAlgorithmRequest();
        change.setName(row.getName()); change.setDifficulty(row.getDifficulty()); change.setStatus(row.getStatus()); change.setConfig(config);
        var saved=administration.configure(admin(),"bubble",change).stream().filter(r->r.getId().equals("bubble")).findFirst().orElseThrow();
        assertEquals("descending",saved.getConfig().sortOrder());
        var issued=game.issueBubbleChallenge(admin(),null,"easy");
        var trace=new edu.algoventure.domain.game.bubble.BubbleTrace(issued.getInput(),issued.getSortOrder());
        var events=new ArrayList<BubbleEventRequest>();
        while(!trace.done()) {
            var event=bubbleEvent(events.size()+1,"move");
            event.setItemId(trace.items().get(trace.pair()).getId()); event.setTargetIndex(trace.pair()+1);
            event.setInputMethod("keyboard"); event.setBefore(trace.snapshot());
            trace.move(event.getItemId(),event.getTargetIndex()); events.add(event);
        }
        events.add(bubbleEvent(events.size()+1,"completed"));
        var upload=new UploadBubbleAttemptRequest();
        upload.setSchemaVersion(1); upload.setEngineVersion("bubble-v1"); upload.setLessonId("bubble"); upload.setMode("play");
        upload.setSource(PracticeSource.MAP); upload.setDifficulty(GameDifficulty.EASY); upload.setInput(issued.getInput());
        upload.setSortOrder(issued.getSortOrder()); upload.setStartedAt(Instant.now()); upload.setEvents(events);
        UUID id=UUID.fromString(issued.getClientAttemptId());
        assertEquals(AttemptStatus.COMPLETED,logs.upload(admin(),id,upload).getStatus());
        var completion=new CompleteLessonRequest();
        completion.setClientAttemptId(id); completion.setLessonId("bubble"); completion.setStage(1);
        assertDoesNotThrow(()->game.complete(admin(),completion));
    }
    private BubbleEventRequest bubbleEvent(int sequence,String kind) {
        var event=new BubbleEventRequest(); event.setEventId(UUID.randomUUID()); event.setSequence(sequence);
        event.setKind(kind); event.setElapsedMs(sequence*100); event.setOccurredAt(Instant.now());
        return event;
    }

    @Test void missingPolicyRandomizesAndIssuedDirectionIsPinned() {
        jdbc.update("UPDATE algorithms SET config=(config::jsonb - 'sortOrder')::text WHERE id='bubble'");
        var orders = new HashSet<String>();
        for (int i=0; i<40; i++) {
            var issued=game.issueBubbleChallenge(admin(), null, "easy");
            orders.add(issued.getSortOrder());
            var stored=challenges.findById(issued.getClientAttemptId()).orElseThrow();
            assertEquals(issued.getSortOrder(), SortOrder.issued(portal.decode(stored.getInputJson(), JsonNode.class)));
            assertEquals(issued.getInput(), SortOrder.values(portal.decode(stored.getInputJson(), JsonNode.class)));
            assertFalse(SortOrder.alreadySorted(issued.getInput(), issued.getSortOrder()));
        }
        assertEquals(Set.of("ascending", "descending"), orders);
    }

    @Test void adaptiveWarmupIssuesAscendingWithoutChangingTheRegularLessonPolicy() {
        policy("bubble", "descending");
        var warmup = game.issueBubbleChallenge(admin(), null, "easy", true);
        assertEquals("ascending", warmup.getSortOrder());
        assertEquals(5, new HashSet<>(warmup.getInput()).size());
        var stored = challenges.findById(warmup.getClientAttemptId()).orElseThrow();
        assertEquals("ascending", SortOrder.issued(portal.decode(stored.getInputJson(), JsonNode.class)));
        assertEquals("descending", game.issueBubbleChallenge(admin(), null, "easy").getSortOrder());
    }

    @Test void teacherOverrideIsDeliveredAndUsedByEverySortGame() {
        var lessons=List.of("bubble","selection","insertion","merge","quick");
        for (String lesson:lessons) policy(lesson,"descending");
        String teacher=accounts.byEmail("instructor@algoventure.edu").id();
        String learner=UUID.randomUUID().toString();
        accounts.create(learner,"sort-direction@example.test","Sort learner","unused-integration-hash",UserRole.LEARNER,UserStatus.ACTIVE);
        var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("Sort directions","",ClassroomLevel.BASIC));
        fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",UUID.randomUUID().toString(),classroom.getId(),learner);
        var configs=new LinkedHashMap<String,AssignmentLessonConfigRequest>();
        for(String lesson:lessons) {
            var config=new AssignmentLessonConfigRequest(300,GameDifficulty.EASY,List.of(3,1,2));
            config.setSortOrder("ascending");
            configs.put(lesson,config);
        }
        var template=assignments.saveTemplate(teacher,null,new SaveAssignmentTemplateRequest("Sort directions","",lessons,configs));
        var delivered=assignments.deliver(teacher,classroom.getId(),new DeliverAssignmentRequest(UUID.randomUUID(),template.id(),LocalDate.now().plusDays(2),List.of(learner)));
        var auth=new UsernamePasswordAuthenticationToken("sort-direction@example.test","");
        assertEquals("ascending",delivered.getLessonConfigs().get("selection").get("sortOrder"));
        var bubble = game.issueBubbleChallenge(auth,delivered.getId(),null);
        assertEquals("ascending", bubble.getSortOrder());
        assertNull(bubble.getDifficulty());
        var issued = new LinkedHashMap<String, SortChallengeService.IssuedSortChallenge>();
        for(String lesson:lessons.subList(1,lessons.size())) {
            assertEquals("descending",sorts.issue(auth,lesson,null,GameDifficulty.HARD).sortOrder());
            var challenge = sorts.issue(auth,lesson,delivered.getId(),GameDifficulty.HARD);
            assertNull(challenge.difficulty());
            assertEquals("ascending", challenge.sortOrder());
            issued.put(lesson, challenge);
        }
        var request=new CompleteLessonRequest();
        request.setLessonId("selection"); request.setAssignmentId(delivered.getId());
        request.setClientAttemptId(UUID.fromString(issued.get("selection").clientAttemptId()));
        request.setActions(List.of(new GameplayActionRequest("select",2)));
        assertThrows(RuntimeException.class,()->sorts.verify(learner,request));
        request.setActions(List.of(new GameplayActionRequest("select",1),new GameplayActionRequest("select",2)));
        assertDoesNotThrow(()->sorts.verify(learner,request));
    }

    @Test void deliveryRechecksTheCurrentInheritedPolicyAndPinsTheAcceptedDirection() {
        String teacher = accounts.byEmail("instructor@algoventure.edu").id();
        String learner = UUID.randomUUID().toString();
        String email = "inherited-sort@example.test";
        accounts.create(learner, email, "Sort learner", "unused-integration-hash", UserRole.LEARNER, UserStatus.ACTIVE);
        var classroom = classrooms.save(teacher, null, new SaveClassroomRequest("Inherited sorting", "", ClassroomLevel.BASIC));
        fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom.getId(), learner);
        var input = List.of(1, 2, 2, 4);
        var draft = new SaveAssignmentTemplateRequest("Inherited direction", "", List.of("bubble"),
            Map.of("bubble", new AssignmentLessonConfigRequest(300, GameDifficulty.EASY, input)));
        policy("bubble", "descending");
        var template = assignments.saveTemplate(teacher, null, draft);
        var request = new DeliverAssignmentRequest(UUID.randomUUID(), template.id(), LocalDate.now().plusDays(2), List.of(learner));
        policy("bubble", "ascending");
        var error = assertThrows(ApplicationException.class, () -> assignments.deliver(teacher, classroom.getId(), request));
        assertTrue(error.getFields().containsKey("algorithmConfigs.bubble.input"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM assignments WHERE assignment_template_id=?", Integer.class, template.id()));
        policy("bubble", "descending");
        var delivered = assignments.deliver(teacher, classroom.getId(), request);
        policy("bubble", "ascending");
        var issued = game.issueBubbleChallenge(new UsernamePasswordAuthenticationToken(email, ""), delivered.getId(), null);
        assertEquals(input, issued.getInput());
        assertEquals("descending", issued.getSortOrder());
        assertFalse(SortOrder.alreadySorted(issued.getInput(), issued.getSortOrder()));
        assertEquals(delivered.getId(), assignments.deliver(teacher, classroom.getId(), request).getId());
    }

    @Test void generatedSortOrderInheritsOnlyAtDelivery() {
        String teacher=accounts.byEmail("instructor@algoventure.edu").id();
        String learner=UUID.randomUUID().toString(), email=learner+"@example.test";
        accounts.create(learner,email,"Test learner","unused-integration-hash",UserRole.LEARNER,UserStatus.ACTIVE);
        var classroom=classrooms.save(teacher,null,new SaveClassroomRequest("D sort test","",ClassroomLevel.BASIC));
        fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)",UUID.randomUUID().toString(),classroom.getId(),learner);
        var auth=new UsernamePasswordAuthenticationToken(email, "");
        var template=assignments.saveTemplate(teacher,null,new SaveAssignmentTemplateRequest("Order test","",
            List.of("bubble","selection"),Map.of("bubble",new AssignmentLessonConfigRequest(300,GameDifficulty.EASY,null))));
        for(String lesson:List.of("bubble","selection"))policy(lesson,"ascending");
        var delivery=assignments.deliver(teacher,classroom.getId(),new DeliverAssignmentRequest(
                UUID.randomUUID(),template.id(),LocalDate.now().plusDays(2),List.of(learner)));
        for(String lesson:List.of("bubble","selection"))policy(lesson,"descending");
        assertEquals("ascending",game.issueBubbleChallenge(auth,delivery.getId(),null).getSortOrder());
        assertEquals("ascending",sorts.issue(auth,"selection",delivery.getId(),GameDifficulty.HARD).sortOrder());
    }

    @Test void assignedGamesGenerateAnUnsolvedDeckWhenStartingValuesAreBlank() {
        String teacher = accounts.byEmail("instructor@algoventure.edu").id();
        String learner = UUID.randomUUID().toString();
        String email = "generated-sort@example.test";
        accounts.create(learner, email, "Sort learner", "unused-integration-hash", UserRole.LEARNER, UserStatus.ACTIVE);
        var classroom = classrooms.save(teacher, null, new SaveClassroomRequest("Generated sorting", "", ClassroomLevel.BASIC));
        fixtures.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom.getId(), learner);
        var auth = new UsernamePasswordAuthenticationToken(email, "");
        var lessons = SortOrder.lessons().stream().sorted().toList();
        for (String direction : List.of("ascending", "descending", "random")) {
            var configs = new LinkedHashMap<String, AssignmentLessonConfigRequest>();
            for (String lesson : lessons) {
                var config = new AssignmentLessonConfigRequest(30, GameDifficulty.HARD, null);
                config.setSortOrder(direction);
                configs.put(lesson, config);
            }
            var template = assignments.saveTemplate(teacher, null,
                new SaveAssignmentTemplateRequest("Generated " + direction, "", lessons, configs));
            var delivery = assignments.deliver(teacher, classroom.getId(), new DeliverAssignmentRequest(
                UUID.randomUUID(), template.id(), LocalDate.now().plusDays(2), List.of(learner)));
            var bubble = game.issueBubbleChallenge(auth, delivery.getId(), null);
            assertFalse(SortOrder.alreadySorted(bubble.getInput(), bubble.getSortOrder()));
            if (!direction.equals("random")) assertEquals(direction, bubble.getSortOrder());
            for (String lesson : lessons.stream().filter(id -> !id.equals("bubble")).toList()) {
                var challenge = sorts.issue(auth, lesson, delivery.getId(), GameDifficulty.HARD);
                assertFalse(SortOrder.alreadySorted(challenge.input(), challenge.sortOrder()));
                if (!direction.equals("random")) assertEquals(direction, challenge.sortOrder());
            }
        }
    }
}
