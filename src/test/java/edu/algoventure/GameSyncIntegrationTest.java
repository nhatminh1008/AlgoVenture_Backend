package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.SaveAssignmentRequest;
import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.ClassroomLevel;
import edu.algoventure.service.AssignmentService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.GameSyncService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GameSyncIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager em;
    @Autowired GameSyncService sync;
    @Autowired ClassroomService classrooms;
    @Autowired AssignmentService assignments;

    private record Player(String id, String bearer) {}

    private Player register() throws Exception {
        var response = mvc.perform(post("/api/game/auth/register").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", UUID.randomUUID() + "@example.test",
                                "password", "Learner@12345", "fullName", "Sync Learner"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        em.flush();
        var payload = json.readTree(response.getContentAsByteArray());
        return new Player(payload.get("userId").asText(), "Bearer " + payload.get("token").asText());
    }

    private JsonNode read(String path, Player player) throws Exception {
        var request = get("/api/game/" + path);
        if (player != null) request.header("Authorization", player.bearer());
        return json.readTree(mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
    }

    @Test void publicIsAnonymousAndMaintenanceDoesNotBypassTokenValidation() throws Exception {
        var learner = register();
        mvc.perform(get("/api/game/me/sync-status")).andExpect(status().isUnauthorized());
        var before = read("sync-status", null);
        assertDoesNotThrow(() -> Instant.parse(before.get("serverTime").asText()));
        assertEquals(9, before.size());
        for (var key : List.of("progressVersion", "notificationsVersion", "classroomsVersion")) {
            assertEquals(0, before.get(key).asLong());
            assertEquals(0, read("sync-status", learner).get(key).asLong());
        }
        db.update("update system_settings set maintenance=true where id=1");
        db.update("update feature_toggles set enabled=not enabled where id='leaderboard'");
        db.update("update algorithms set status='Draft' where id='bubble'");
        var personal = read("me/sync-status", learner);
        assertTrue(personal.get("maintenance").asBoolean());
        assertTrue(read("sync-status", null).get("maintenance").asBoolean());
        for (var key : List.of("settingsVersion", "featuresVersion", "lessonRulesVersion"))
            assertTrue(personal.get(key).asLong() > before.get(key).asLong(), key);
        assertEquals(before.get("achievementsVersion"), personal.get("achievementsVersion"));
        assertTrue(personal.get("progressVersion").asLong() > 0);
        assertTrue(personal.get("notificationsVersion").asLong() > Integer.MAX_VALUE);
        em.clear();
        mvc.perform(get("/api/game/me/state").header("Authorization", learner.bearer()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MAINTENANCE"));
        mvc.perform(post("/api/game/me/search-challenges").header("Authorization", learner.bearer())
                        .param("lessonId", "linear").param("difficulty", "easy"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MAINTENANCE"));
        db.update("update app_users set auth_version=auth_version+1 where id=?", learner.id());
        em.clear();
        mvc.perform(get("/api/game/me/sync-status").header("Authorization", learner.bearer()))
                .andExpect(status().isUnauthorized());
    }

    @Test void eachSignedInProbeUsesOnlyTheAuthenticatedPlayersCurrentVersions() throws Exception {
        var learner = register();
        var other = register();
        db.update("""
                insert into game_user_versions(user_id,progress) values (?,91)
                on conflict(user_id) do update set progress=excluded.progress
                """, learner.id());
        var personal = read("me/sync-status", learner);
        assertEquals(9, personal.size());
        assertEquals(91, personal.path("progressVersion").asLong());
        assertEquals(sync.status(other.id()).progressVersion(), read("me/sync-status", other).path("progressVersion").asLong());
        db.update("update game_user_versions set progress=92 where user_id=?", learner.id());
        assertEquals(92, read("me/sync-status", learner).path("progressVersion").asLong());
        assertEquals(0, read("sync-status", learner).path("progressVersion").asLong());
    }

    @Test void enrollmentDeliveryClosureArchiveQuizAndRemovalOnlyAffectMembers() throws Exception {
        String learner = register().id(), other = register().id();
        var before = sync.status(learner);
        var unrelated = sync.status(other);
        String teacher = db.queryForObject("select id from app_users where email='instructor@algoventure.edu'", String.class);
        String room = classrooms.save(teacher, null,
                new SaveClassroomRequest("HTTP sync test", "", ClassroomLevel.BASIC)).getId();
        em.flush();
        db.update("insert into enrollments(id,class_id,user_id) values(?,?,?)", UUID.randomUUID().toString(), room, learner);
        var enrolled = assertRoomChanged(before, learner);
        String delivery = assignments.save(teacher, null, new SaveAssignmentRequest(room, "HTTP sync test", "",
                AssignmentStatus.ACTIVE, LocalDate.now().plusDays(5), List.of("bubble"))).getId();
        var delivered = assertRoomChanged(enrolled, learner);
        db.update("""
                insert into game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json)
                values(?,?,'bubble',?,'easy','{}')
                """, UUID.randomUUID().toString(), learner, delivery);
        var issued = sync.status(learner);
        assertNotEquals(delivered.classroomsVersion(), issued.classroomsVersion());
        assertEquals(delivered.notificationsVersion(), issued.notificationsVersion());
        assignments.close(teacher, delivery);
        var closed = assertRoomChanged(issued, learner);
        assignments.archive(teacher, delivery);
        var archived = assertRoomChanged(closed, learner);
        db.update("insert into quizzes(id,class_id,title,description,status,questions) values(?,?,'Q','','Published','[]')",
                UUID.randomUUID().toString(), room);
        var quiz = assertRoomChanged(archived, learner);
        db.update("update classrooms set archived_at=now() where id=?", room);
        var inactive = assertRoomChanged(quiz, learner);
        db.update("delete from enrollments where class_id=? and user_id=?", room, learner);
        var removed = assertRoomChanged(inactive, learner);
        db.update("delete from quizzes where class_id=?", room);
        assertEquals(removed.classroomsVersion(), sync.status(learner).classroomsVersion());
        assertEquals(unrelated.classroomsVersion(), sync.status(other).classroomsVersion());
        assertEquals(unrelated.notificationsVersion(), sync.status(other).notificationsVersion());
    }

    private GameSyncService.Status assertRoomChanged(GameSyncService.Status before, String learner) {
        em.flush();
        var after = sync.status(learner);
        assertNotEquals(before.classroomsVersion(), after.classroomsVersion());
        assertNotEquals(before.notificationsVersion(), after.notificationsVersion());
        return after;
    }

    @Test void gameplayUploadsDoNotInvalidateHeavyStateUntilTheResultChanges() throws Exception {
        var player = register();
        var before = sync.status(player.id());
        db.update("""
                insert into game_challenges(id,user_id,lesson_id,difficulty,input_json)
                values(?,?,'selection','easy','{}')
                """, UUID.randomUUID().toString(), player.id());
        var initial = sync.status(player.id());
        assertNotEquals(before.progressVersion(), initial.progressVersion());
        assertEquals(before.classroomsVersion(), initial.classroomsVersion());
        String id = UUID.randomUUID().toString();
        db.update("""
                insert into learning_attempts(user_id, client_attempt_id, lesson_id, metadata, started_at, status)
                values (?, ?, 'bubble', '{}', now(), 'in_progress')
                """, player.id(), id);
        var started = sync.status(player.id());
        assertNotEquals(initial.progressVersion(), started.progressVersion());
        db.update("update learning_attempts set event_count=1,status='in_progress' where client_attempt_id=?", id);
        var uploaded = sync.status(player.id());
        assertEquals(started.progressVersion(), uploaded.progressVersion());
        assertEquals(started.notificationsVersion(), uploaded.notificationsVersion());
        db.update("update learning_attempts set status='timed_out' where client_attempt_id=?", id);
        var finished = read("me/sync-status", player);
        assertNotEquals(started.progressVersion(), finished.get("progressVersion").asLong());
        assertNotEquals(started.notificationsVersion(), finished.get("notificationsVersion").asLong());
    }
}
