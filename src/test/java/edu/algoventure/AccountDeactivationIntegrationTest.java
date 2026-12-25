package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ApplicationError;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdminService;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountDeactivationIntegrationTest {
    @Test
    void lifecycleUsesOneDurableEventPerTransitionAndRevokesOldJwt() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var user = create(admin, "learner");
        String id = user.path("id").asText();
        String email = user.path("email").asText();
        var token = "Bearer " + body(mvc.perform(post("/api/game/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email",email,"password",PASSWORD))))
                .andExpect(status().isOk()).andReturn()).path("token").asText();
        for (String command : List.of("deactivate", "deactivate", "reactivate", "reactivate")) {
            mvc.perform(put("/api/admin/users/{id}/" + command, id).session(admin).with(csrf()))
                    .andExpect(status().isNoContent());
            mvc.perform(post("/api/game/me/account-ticket").header("Authorization", token))
                    .andExpect(command.equals("deactivate") ? status().isForbidden() : status().isUnauthorized());
        }
        assertEquals(List.of("AccountDeactivated", "AccountReactivated"), jdbc.queryForList(
                "SELECT event_type FROM account_outbox WHERE account_id=? AND recipient=? ORDER BY auth_version",
                String.class, id, email));
    }

    private static final String PASSWORD = "Deactivation@Test123";
    private static final String MESSAGE = "Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor.";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    @Autowired AdminService adminService;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;

    @ParameterizedTest
    @CsvSource({"learner,Active", "learner,Suspended", "instructor,Active", "instructor,Suspended",
        "admin,Active", "admin,Suspended"})
    void deactivationRevokesAccessPreservesAccountAndAuditsOnce(String role, String previousStatus) throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var target = create(admin, role);
        String id = target.path("id").asText();
        String email = target.path("email").asText();
        var portal = login(email, PASSWORD);
        String token = "Bearer " + body(mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andExpect(status().isOk()).andReturn()).path("token").asText();
        mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk());
        if ("Suspended".equals(previousStatus)) {
            mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
                .andExpect(status().isNoContent());
        }
        entities.flush();
        var before = jdbc.queryForMap("""
            SELECT email,name,password_hash,role,joined,date_of_birth,phone,address,
                   game_id,display_name,avatar,avatar_image FROM app_users WHERE id=?
            """, id);
        long version = version(id);

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(put("/api/admin/users/{id}/deactivate", id).session(admin).with(csrf()))
                .andExpect(status().isNoContent());
        }
        entities.flush();
        assertEquals("Deactive", accounts.byId(id).status());
        assertEquals(version + 1, version(id));
        assertEquals(before, jdbc.queryForMap("""
            SELECT email,name,password_hash,role,joined,date_of_birth,phone,address,
                   game_id,display_name,avatar,avatar_image FROM app_users WHERE id=?
            """, id));
        assertEquals(1, auditCount(id));
        var logs = body(mvc.perform(get("/api/admin/analytics").session(admin))
            .andExpect(status().isOk()).andReturn()).path("logs");
        JsonNode event = null;
        for (var row : logs) {
            if (id.equals(row.path("targetAccountId").asText()) && "user.deactivate".equals(row.path("action").asText())) event = row;
        }
        assertNotNull(event);
        assertEquals(accounts.byEmail("admin@algoventure.edu").id(), event.path("actorId").asText());
        assertEquals("admin@algoventure.edu", event.path("actorEmail").asText());
        assertEquals(email, event.path("targetAccountEmail").asText());
        assertEquals(List.of("status"), json.convertValue(event.path("changedFields"), List.class));
        assertFalse(event.path("createdAt").asText().isBlank());

        mvc.perform(get("/api/auth/me").session(portal)).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"));
        mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED")).andExpect(jsonPath("$.message").value(MESSAGE));
        mvc.perform(post("/api/game/auth/login").contentType("application/json")
            .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"));
        mvc.perform(put("/api/admin/users/{id}/lock", id).session(admin).with(csrf()))
            .andExpect(status().isNoContent());
        mvc.perform(put("/api/admin/users/{id}/unlock", id).session(admin).with(csrf()))
            .andExpect(status().isBadRequest());
        assertEquals("Deactive", accounts.byId(id).status());
        assertEquals(version + 1, version(id));
    }

    @Test
    void deactivationKeepsExistingLessonHistory() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String id = create(admin, "learner").path("id").asText();
        String receipt = UUID.randomUUID().toString();
        jdbc.update("""
            INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
            VALUES (?,?,'bubble',1,CURRENT_TIMESTAMP,true,false)
            """, receipt, id);
        var before = jdbc.queryForMap("SELECT * FROM completion_records WHERE id=?", receipt);
        mvc.perform(put("/api/admin/users/{id}/deactivate", id).session(admin).with(csrf()))
            .andExpect(status().isNoContent());
        entities.flush();
        assertEquals(before, jdbc.queryForMap("SELECT * FROM completion_records WHERE id=?", receipt));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM app_users WHERE id=?", Integer.class, id));
    }

    @Test
    void adminCannotDeactivateSelf() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String id = accounts.byEmail("admin@algoventure.edu").id();
        long version = version(id);
        mvc.perform(put("/api/admin/users/{id}/deactivate", id).session(admin).with(csrf()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message")
                .value("Bạn không thể tự vô hiệu hóa tài khoản của mình."));
        assertEquals("Active", accounts.byId(id).status());
        assertEquals(version, version(id));
        assertEquals(0, auditCount(id));
    }

    @Test
    void lastActiveAdminIsProtectedEvenIfCallerWasSuspended() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String target = create(admin, "admin").path("id").asText();
        accounts.updateStatus(accounts.byEmail("admin@algoventure.edu").id(), UserStatus.SUSPENDED);
        var caller = new UsernamePasswordAuthenticationToken("admin@algoventure.edu", null, List.of());
        var denied = assertThrows(ApplicationException.class, () -> adminService.deactivateUser(caller, target));
        assertEquals(ApplicationError.ACCESS_DENIED, denied.getError());
        assertEquals("Active", accounts.byId(target).status());
        assertEquals(0, auditCount(target));
    }

    @ParameterizedTest
    @ValueSource(strings = {"learner", "instructor"})
    void nonAdminCannotDeactivateAccounts(String role) throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var caller = create(admin, role);
        String target = create(admin, "learner").path("id").asText();
        var session = login(caller.path("email").asText(), PASSWORD);
        mvc.perform(put("/api/admin/users/{id}/deactivate", target).session(session).with(csrf()))
            .andExpect(status().isForbidden());
        assertEquals("Active", accounts.byId(target).status());
        assertEquals(0, auditCount(target));
    }

    @Test
    void endpointRequiresAuthenticationAndCsrfAndExistingTarget() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String target = create(admin, "learner").path("id").asText();
        mvc.perform(put("/api/admin/users/{id}/deactivate", target).with(csrf()))
            .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/admin/users/{id}/deactivate", target).session(admin))
            .andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/users/{id}/deactivate", UUID.randomUUID()).session(admin).with(csrf()))
            .andExpect(status().isNotFound());
        assertEquals("Active", accounts.byId(target).status());
        assertEquals(0, auditCount(target));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentDeactivationsIncrementVersionAndAuditOnlyOnce() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        String id = create(admin, "learner").path("id").asText();
        long version = version(id);
        try {
            var ready = new CountDownLatch(2);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var action = (Callable<Integer>) () -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return mvc.perform(put("/api/admin/users/{id}/deactivate", id).session(admin).with(csrf()))
                        .andReturn().getResponse().getStatus();
                };
                var first = pool.submit(action);
                var second = pool.submit(action);
                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();
                assertEquals(204, first.get(15, TimeUnit.SECONDS));
                assertEquals(204, second.get(15, TimeUnit.SECONDS));
            }
            assertEquals(version + 1, version(id));
            assertEquals(1, auditCount(id));
        } finally {
            jdbc.update("DELETE FROM audit_events WHERE target_account_id=? OR actor_id=?", id, id);
            jdbc.update("DELETE FROM app_users WHERE id=?", id);
        }
    }

    private MockHttpSession login(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("email", email, "password", password))))
            .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private JsonNode create(MockHttpSession admin, String role) throws Exception {
        return body(mvc.perform(post("/api/admin/users").session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(Map.of("email", "deactivate-" + UUID.randomUUID() + "@example.test",
                "name", "Deactivation QA", "password", PASSWORD, "role", role, "status", "Active",
                "profile", Map.of("phone", "+84 912345678", "address", "Preserve address")))))
            .andExpect(status().isCreated()).andReturn());
    }

    private long version(String id) {
        return jdbc.queryForObject("SELECT auth_version FROM app_users WHERE id=?", Long.class, id);
    }

    private int auditCount(String id) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE target_account_id=? AND action='user.deactivate'",
            Integer.class, id);
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }
}
