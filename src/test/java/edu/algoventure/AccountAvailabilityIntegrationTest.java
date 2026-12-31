package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.service.AccountService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PersistenceFixture.class)
@Transactional
class AccountAvailabilityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    @Autowired PasswordEncoder passwords;
    @Autowired PersistenceFixture db;
    private static final String PASSWORD = "Learner@Test123";

    @ParameterizedTest
    @ValueSource(strings = {"bubble", "selection", "insertion", "merge", "quick", "linear", "binary",
            "stack-mixed", "queue-mixed", "graph-basics", "bfs", "dfs", "dijkstra"})
    void initialDifficultyOpensAllLowerLevelsWithoutInventingProgress(String lesson) throws Exception {
        String email = create(UserRole.LEARNER);
        String token = token(email, PASSWORD);
        for (String initial : new String[]{"Easy", "Medium", "Hard"}) {
            db.update("UPDATE algorithms SET difficulty=?,status='Published' WHERE id=?", initial, lesson);
            int max = initial.equals("Easy") ? 0 : initial.equals("Medium") ? 1 : 2;
            for (int level = 0; level < 3; level++) {
                mvc.perform(issue(lesson, level).header("Authorization", token))
                    .andExpect(status().is(level <= max ? 201 : 400));
            }
            assertEquals(0, db.scalar("SELECT count(*) FROM completion_records WHERE user_id=?", Integer.class,
                    accounts.idByEmail(email)));
        }
        // Login/config refresh must not erase completion history or fabricate an award.
        String refreshed = token(email, PASSWORD);
        mvc.perform(issue(lesson, 0).header("Authorization", refreshed)).andExpect(status().isCreated());
        db.update("UPDATE algorithms SET difficulty='Easy' WHERE id=?", lesson);
        String uid = accounts.idByEmail(email);
        db.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) "
                + "VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)", UUID.randomUUID().toString(), uid, lesson);
        mvc.perform(issue(lesson, 2).header("Authorization", refreshed)).andExpect(status().isBadRequest());
    }

    @Test void transferredBubbleEasyOnlyOpensMediumAndKeepsHardLocked() throws Exception {
        String email = create(UserRole.LEARNER), uid = accounts.idByEmail(email);
        db.update("UPDATE algorithms SET difficulty='Easy',status='Published' WHERE id='bubble'");
        db.update("INSERT INTO guest_bubble_transfers(trial_id,user_id,completed_levels) VALUES (?,?,1)", UUID.randomUUID(), uid);
        db.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) "
                + "VALUES (?,?,'bubble',1,CURRENT_TIMESTAMP,true,false)", UUID.randomUUID().toString(), uid);
        String token = token(email, PASSWORD);
        mvc.perform(issue("bubble", 1).header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(issue("bubble", 2).header("Authorization", token)).andExpect(status().isBadRequest());
        mvc.perform(issue("bubble", 2).header("Authorization", token(email, PASSWORD))).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7})
    void transferredBubbleDifficultiesRequireEveryEarlierResult(int completedLevels) throws Exception {
        String email = create(UserRole.LEARNER), uid = accounts.idByEmail(email);
        db.update("UPDATE algorithms SET difficulty='Easy',status='Published' WHERE id='bubble'");
        db.update("INSERT INTO guest_bubble_transfers(trial_id,user_id,completed_levels) VALUES (?,?,?)",
                UUID.randomUUID(), uid, completedLevels);
        String token = token(email, PASSWORD);
        for (int level = 0; level < 3; level++) {
            int prerequisites = (1 << level) - 1;
            mvc.perform(issue("bubble", level).header("Authorization", token))
                    .andExpect(status().is((completedLevels & prerequisites) == prerequisites ? 201 : 400));
        }
    }

    @Test void omittedDifficultyCannotBypassMapGate() throws Exception {
        String token = token(create(UserRole.LEARNER), PASSWORD);
        db.update("UPDATE algorithms SET difficulty='Easy' WHERE id IN ('bubble','selection','linear')");
        for (var request : new MockHttpServletRequestBuilder[]{post("/api/game/me/bubble-challenges"),
                post("/api/game/me/sort-challenges").param("lessonId", "selection"),
                post("/api/game/me/search-challenges").param("lessonId", "linear")})
            mvc.perform(request.header("Authorization", token)).andExpect(status().isBadRequest());
    }

    @Test void adminCreatesUniqueUsernameAndIdentifiersCannotChange() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String email = "identity-" + UUID.randomUUID() + "@example.test";
        String username = "identity_" + UUID.randomUUID().toString().substring(0, 8);
        var payload = Map.of("email", email, "username", username.toUpperCase(), "name", "Identity QA",
                "password", PASSWORD, "role", "learner", "status", "Suspended");
        var created = read(post("/api/admin/users").session(admin).with(csrf()), payload, 201);
        assertEquals(username, created.path("username").asText());
        assertEquals("Active", created.path("status").asText());
        read(post("/api/admin/users").session(admin).with(csrf()), Map.of("email", "other-" + email,
                "username", username, "name", "Duplicate", "password", PASSWORD, "role", "learner"), 409);
        String token = token(username, PASSWORD);
        read(put("/api/game/auth/username").header("Authorization", token), Map.of("username", username + "x"), 400);
        read(put("/api/game/auth/username").header("Authorization", token), Map.of("username", username), 200);
        var instructorEmail = create(UserRole.INSTRUCTOR);
        var instructor = login(instructorEmail, PASSWORD);
        read(put("/api/profile").session(instructor).with(csrf()),
                Map.of("email", "changed@example.test", "name", "Changed"), 400);
        read(put("/api/profile").session(instructor).with(csrf()),
                Map.of("email", instructorEmail, "name", "Changed", "username", "late_username"), 400);
        assertNull(accounts.byEmail(instructorEmail).getUsername());
        assertNotEquals("Changed", accounts.byEmail(instructorEmail).name());
        assertEquals(created.path("id").asText(), accounts.authenticate(username, PASSWORD).id());
    }

    @Test void legacyAdminCreationKeepsRequestedSuspendedStatusWithOptionalUsername() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String email = "suspended-" + UUID.randomUUID() + "@example.test";
        String username = "suspended_" + UUID.randomUUID().toString().substring(0, 8);
        var created = read(post("/api/admin/users").session(admin).with(csrf()), Map.of("email", email,
                "username", username, "name", "Suspended legacy Admin", "password", PASSWORD,
                "role", "admin", "status", "Suspended"), 201);
        assertEquals("Suspended", created.path("status").asText());
        assertEquals(username, created.path("username").asText());
        read(post("/api/game/auth/login"), Map.of("email", email, "password", PASSWORD), 403);
    }

    @Test void technicalLockBlocksJoinWithoutArchivingOrSendingClassroomNotices() throws Exception {
        var owner = login("instructor@algoventure.edu", "Instructor@Test123");
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var room = read(post("/api/instructor/classes").session(owner).with(csrf()),
                Map.of("name", "Availability QA", "description", "", "level", "basic"), 201);
        String cid = room.path("id").asText();
        String invite = read(post("/api/instructor/classes/" + cid + "/join-code").session(owner).with(csrf()),
                null, 200).path("code").asText();
        String learner = token(create(UserRole.LEARNER), PASSWORD);
        read(post("/api/learner/classes/join").header("Authorization", learner),
                Map.of("code", invite), 201);
        String outsider = token(create(UserRole.LEARNER), PASSWORD);
        String teacher = token("instructor@algoventure.edu", "Instructor@Test123");
        var lock = read(put("/api/admin/classes/" + cid + "/lock").session(admin).with(csrf()), Map.of("locked", true), 200);
        assertTrue(lock.hasNonNull("lockedAt"));
        assertFalse(lock.hasNonNull("archivedAt"));
        for (String bearer : new String[]{learner, teacher}) {
            var feed = read(get("/api/learner/game-notifications").header("Authorization", bearer), null, 200);
            assertFalse(feed.findValuesAsText("classroomId").contains(cid));
        }
        var feed = read(get("/api/learner/game-notifications").header("Authorization", outsider), null, 200);
        assertFalse(feed.findValuesAsText("classroomId").contains(cid));
        var preview = read(get("/api/game/instructor-preview/classes").header("Authorization", teacher), null, 200);
        assertTrue(preview.findValuesAsText("id").contains(cid));
        read(get("/api/game/instructor-preview/classes/" + cid + "/assignments").header("Authorization", teacher), null, 200);
        read(post("/api/learner/classes/join").header("Authorization", outsider),
                Map.of("code", invite), 409);
        read(put("/api/admin/classes/" + cid + "/lock").session(admin).with(csrf()), Map.of("locked", false), 200);
        assertFalse(read(get("/api/learner/game-notifications").header("Authorization", learner), null, 200)
                .findValuesAsText("classroomId").contains(cid));
        String renewed = read(post("/api/instructor/classes/" + cid + "/join-code").session(owner).with(csrf()),
                null, 200).path("code").asText();
        read(post("/api/learner/classes/join").header("Authorization", outsider),
                Map.of("code", renewed), 201);
        assertEquals(2, db.scalar("SELECT count(*) FROM enrollments WHERE class_id=?", Integer.class, cid));
    }

    @Test void maintenanceBroadcastIncludesUnplayedLearnersAndInstructorsAndPersistsAfterRestore() throws Exception {
        String email = create(UserRole.LEARNER), uid = accounts.idByEmail(email);
        String token = token(email, PASSWORD), outsider = token(create(UserRole.LEARNER), PASSWORD);
        db.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) "
                + "VALUES (?,?,?,1,CURRENT_TIMESTAMP,true,false)", UUID.randomUUID().toString(), uid, "bubble");
        var owner = login("instructor@algoventure.edu", "Instructor@Test123");
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var payload = json.createObjectNode().put("difficulty", "Easy").put("status", "Unpublished");
        payload.set("config", json.valueToTree(Map.of("timeLimit", 120, "hintsAllowed", true,
                "prerequisites", List.of(), "timeLimitsByDifficulty", Map.of(), "sortOrder", "random")));
        String path = "/api/admin/algorithms/bubble";
        read(put(path).session(admin).with(csrf()), payload, 200);
        for (String bearer : new String[]{token, outsider}) {
            var notices = read(get("/api/learner/game-notifications").header("Authorization", bearer), null, 200);
            assertEquals(List.of("MAINTENANCE"), notices.findValuesAsText("kind"));
        }
        assertTrue(read(get("/api/instructor/notices").session(owner), null, 200)
                .findValuesAsText("kind").contains("MAINTENANCE"));
        mvc.perform(issue("bubble", 0).header("Authorization", token)).andExpect(status().isNotFound());
        assertEquals(1, db.scalar("SELECT count(*) FROM completion_records WHERE user_id=?", Integer.class, uid));
        read(put(path).session(admin).with(csrf()), payload.put("status", "Publish"), 200);
        assertEquals(List.of("MAINTENANCE"), read(get("/api/learner/game-notifications")
                .header("Authorization", token), null, 200).findValuesAsText("kind"));
    }

    @Test void lessonNameIsImmutableAndOtherConfigurationStillUpdates() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String original = db.scalar("SELECT name FROM algorithms WHERE id='bubble'", String.class);
        var payload = json.createObjectNode().put("difficulty", "Easy").put("status", "Publish");
        payload.set("config", json.valueToTree(Map.of("timeLimit", 120, "hintsAllowed", true,
                "prerequisites", List.of(), "timeLimitsByDifficulty", Map.of(), "sortOrder", "random")));
        for (String name : new String[]{"Renamed lesson", "", " \t\r\n", "A".repeat(101)}) {
            payload.put("name", name);
            var error = read(put("/api/admin/algorithms/bubble").session(admin).with(csrf()), payload, 400);
            assertTrue(error.path("errors").has("name"));
            assertEquals(original, db.scalar("SELECT name FROM algorithms WHERE id='bubble'", String.class));
        }
        payload.remove("name");
        read(put("/api/admin/algorithms/bubble").session(admin).with(csrf()), payload, 200);
        payload.put("name", original);
        read(put("/api/admin/algorithms/bubble").session(admin).with(csrf()), payload, 200);
        assertEquals(original, db.scalar("SELECT name FROM algorithms WHERE id='bubble'", String.class));
    }

    @Test
    void userPagesFilterBeforePagingAndKeepLegacyList() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        for (int i = 0; i < 3; i++) {
            String id = UUID.randomUUID().toString();
            accounts.create(id, "paged-" + i + "@example.test", "Đức Paged Learners", "unused",
                    i == 2 ? UserRole.INSTRUCTOR : UserRole.LEARNER, UserStatus.ACTIVE);
            if (i == 0) accounts.initializeUsername(id, "paged_user");
        }
        mvc.perform(get("/api/admin/users").session(admin).param("page", "0").param("size", "1")
                        .param("q", "đỨc paged").param("role", "learner"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value("Đức Paged Learners"));
        var first = read(get("/api/admin/users").session(admin).param("page", "0").param("size", "1")
                .param("q", " PAGED LEARNERS ").param("role", "Learner"), null, 200);
        assertEquals(2, first.path("total").asInt());
        assertEquals(2, first.path("totalPages").asInt());
        assertEquals(1, first.path("items").size());
        var second = read(get("/api/admin/users").session(admin).param("page", "1").param("size", "1")
                .param("q", "paged-").param("role", "learner"), null, 200);
        assertEquals(1, second.path("page").asInt());
        assertNotEquals(first.at("/items/0/id"), second.at("/items/0/id"));
        assertEquals("learner", second.at("/items/0/role").asText());
        mvc.perform(get("/api/admin/users").session(admin).param("page", "0").param("q", "PAGED_USER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].username").value("paged_user"));
        mvc.perform(get("/api/admin/users").session(admin).param("page", "0").param("q", "%"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/admin/users").session(admin).param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/users").session(admin).param("page", "0").param("size", "51")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/users").session(admin).param("page", "0").param("role", "unknown")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/users").session(admin)).andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
    }

    private MockHttpServletRequestBuilder issue(String lesson, int level) {
        String difficulty = new String[]{"easy", "medium", "hard"}[level];
        if (lesson.equals("bubble")) return post("/api/game/me/bubble-challenges").param("difficulty", difficulty);
        if (lesson.equals("stack-mixed") || lesson.equals("queue-mixed"))
            return post("/api/game/me/collection-challenges").param("lessonId", lesson).param("difficulty", difficulty);
        if (lesson.equals("graph-basics") || lesson.equals("bfs") || lesson.equals("dfs") || lesson.equals("dijkstra"))
            return post("/api/game/me/graph-challenges").param("lessonId", lesson).param("client", "unity")
                    .param("randomInput", "true").param("level", String.valueOf(level));
        return post("/api/game/me/" + (lesson.equals("linear") || lesson.equals("binary") ? "search" : "sort") + "-challenges")
                .param("lessonId", lesson).param("difficulty", difficulty);
    }

    private String create(UserRole role) {
        String email = UUID.randomUUID() + "@example.test";
        accounts.create(UUID.randomUUID().toString(), email, "Availability QA", passwords.encode(PASSWORD), role, UserStatus.ACTIVE);
        return email;
    }
    private String token(String identifier, String password) throws Exception {
        return "Bearer " + read(post("/api/game/auth/login"), Map.of(identifier.contains("@") ? "email" : "username", identifier, "password", password), 200).path("token").asText();
    }
    private MockHttpSession login(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    private JsonNode read(MockHttpServletRequestBuilder request, Object payload, int expected) throws Exception {
        if (payload != null) request.contentType("application/json").content(json.writeValueAsString(payload));
        String content = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return content.isEmpty() ? json.nullNode() : json.readTree(content);
    }
}
