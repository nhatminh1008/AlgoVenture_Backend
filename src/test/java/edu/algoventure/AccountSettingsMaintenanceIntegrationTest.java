package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.service.AdminService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"spring.mail.host=127.0.0.1", "app.auth.password-reset.from=no-reply@example.test",
        "app.auth.password-reset.public-url=http://127.0.0.1:5173/"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountSettingsMaintenanceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminService adminService;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean JavaMailSender mail;
    private static final String PASSWORD = "Learner@Test123";

    @Test void reactivationPreservesTheExistingAccountAndRequiresFreshAuthentication() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var user = create(admin, "learner");
        String id = user.path("id").asText();
        String token = token(user);
        mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isOk());
        var before = jdbc.queryForMap("SELECT email,username,name,password_hash,role,joined,game_id,display_name,avatar FROM app_users WHERE id=?", id);
        jdbc.update("INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded) VALUES (?,?,'bubble',1,CURRENT_TIMESTAMP,true,false)", UUID.randomUUID().toString(), id);
        access(admin, id, "deactivate", 204);
        mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isForbidden());
        access(admin, id, "reactivate", 204);
        access(admin, id, "reactivate", 204);
        assertEquals(before, jdbc.queryForMap("SELECT email,username,name,password_hash,role,joined,game_id,display_name,avatar FROM app_users WHERE id=?", id));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM completion_records WHERE user_id=?", Integer.class, id));
        assertEquals("Active", userState(admin,id));
        mvc.perform(get("/api/game/me/state").header("Authorization", token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/game/me/state").header("Authorization", token(user))).andExpect(status().isOk())
                ;
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE target_account_id=? AND action='user.reactivate'", Integer.class, id));
    }

    @Test void onlyAdminCanReactivateAndSuspendedIsNotDeactivated() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var user = create(admin, "learner");
        String id = user.path("id").asText();
        access(admin,id,"deactivate",204);
        mvc.perform(put("/api/admin/users/"+id+"/reactivate").with(csrf())).andExpect(status().isUnauthorized());
        access(login("instructor@algoventure.edu", "Instructor@Test123"), id,"reactivate",403);
        var other = create(admin,"learner");
        access(login(other.path("email").asText(), PASSWORD),id,"reactivate",403);
        assertEquals("Deactive", userState(admin,id));
        access(admin,id,"reactivate",204);
        access(admin,id,"lock",204);
        access(admin,id,"reactivate",400);
        assertEquals("Suspended",userState(admin,id));
    }

    @Test @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void emailIsSentOnceAfterCommitAndReactivationDoesNotSendEmail() throws Exception {
        var admin = login("admin@algoventure.edu", "Admin@Test123");
        var user=create(admin,"learner"); String id=user.path("id").asText();
        access(admin,id,"deactivate",204);
        var message=ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail,timeout(3000)).send(message.capture());
        assertEquals(user.path("email").asText(),message.getValue().getTo()[0]);
        assertTrue(message.getValue().getText().contains("vô hiệu hóa"));
        assertTrue(message.getValue().getText().contains("+07:00"));
        assertTrue(message.getValue().getText().contains("liên hệ"));
        access(admin,id,"deactivate",204);
        access(admin,id,"reactivate",204);
        verify(mail,times(1)).send(any(SimpleMailMessage.class));
    }

    @Test @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void failedOrRolledBackDeactivationNeverSendsEmail() throws Exception {
        var admin=login("admin@algoventure.edu","Admin@Test123"); var user=create(admin,"learner");
        var actor=UsernamePasswordAuthenticationToken.authenticated("admin@algoventure.edu", "unused", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            adminService.deactivateUser(actor,user.path("id").asText());
            throw new IllegalStateException("force test rollback");
        }));
        assertEquals("Active",userState(admin,user.path("id").asText()));
        String self=jdbc.queryForObject("SELECT id FROM app_users WHERE email='admin@algoventure.edu'",String.class);
        access(admin,self,"deactivate",400);
        verifyNoInteractions(mail);
    }

    @Test @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void smtpFailureCannotRollbackTheCommittedStatusOrTriggerRetryDuplicates() throws Exception {
        doThrow(new MailSendException("simulated SMTP failure")).when(mail).send(any(SimpleMailMessage.class));
        var admin=login("admin@algoventure.edu","Admin@Test123"); var user=create(admin,"learner");
        access(admin,user.path("id").asText(),"deactivate",204);
        verify(mail,timeout(3000)).send(any(SimpleMailMessage.class));
        assertEquals("Deactive",userState(admin,user.path("id").asText()));
        access(admin,user.path("id").asText(),"deactivate",204);
        verify(mail,times(1)).send(any(SimpleMailMessage.class));
    }

    @Test @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentDeactivationProducesOneEmail() throws Exception {
        var admin=login("admin@algoventure.edu","Admin@Test123"); var user=create(admin,"learner");
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> {access(admin,user.path("id").asText(),"deactivate",204); return true;});
            var b=pool.submit(() -> {access(admin,user.path("id").asText(),"deactivate",204); return true;});
            assertTrue(a.get(10,TimeUnit.SECONDS)); assertTrue(b.get(10,TimeUnit.SECONDS));
        }
        verify(mail,timeout(3000).times(1)).send(any(SimpleMailMessage.class));
    }

    @ParameterizedTest @ValueSource(strings={"learner","instructor","admin"})
    void maintenanceBlocksExistingGameSessionsAndDoesNotCompleteTheirAttempt(String role) throws Exception {
        var admin=login("admin@algoventure.edu","Admin@Test123"); var user=create(admin,role);
        String token=token(user), id=user.path("id").asText();
        var issued=read(post("/api/game/me/bubble-challenges").param("difficulty","easy").header("Authorization",token),null,201);
        int before=jdbc.queryForObject("SELECT count(*) FROM game_challenges WHERE user_id=?",Integer.class,id);
        var enabled=read(put("/api/admin/settings").session(admin).with(csrf()),
                Map.of("maintenance",true,"maintenanceReason","QA database upgrade", "maintenanceEstimatedEndAt",OffsetDateTime.now().plusHours(1).toString()),200);
        assertTrue(enabled.path("maintenanceState").path("enabled").asBoolean());
        assertTrue(enabled.path("maintenanceState").path("startedAt").isTextual());
        var error=read(get("/api/game/me/state").header("Authorization",token),null,503);
        assertEquals("MAINTENANCE",error.path("code").asText());
        assertEquals("QA database upgrade",error.path("maintenance").path("reason").asText());
        read(post("/api/game/me/bubble-challenges").param("difficulty","easy").header("Authorization",token),null,503);
        read(post("/api/game/me/completions").header("Authorization",token),Map.of("clientAttemptId",issued.path("clientAttemptId").asText(),"lessonId","bubble","stars",3),503);
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM game_challenges WHERE user_id=?",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM completion_records WHERE user_id=?",Integer.class,id));
        mvc.perform(get("/api/maintenance")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.reason").value("QA database upgrade")).andExpect(jsonPath("$.updatedBy").doesNotExist());
        mvc.perform(get("/api/game/settings")).andExpect(status().isOk()).andExpect(jsonPath("$.maintenanceState.enabled").value(true));
        mvc.perform(get("/api/game/me/state").header("Authorization",token(user)))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MAINTENANCE"));
        mvc.perform(get("/api/game/features")).andExpect(status().isOk());
        var notices=mvc.perform(get("/api/learner/game-notifications").header("Authorization",token));
        if ("admin".equals(role)) {
            notices.andExpect(status().isForbidden());
            mvc.perform(post("/api/learner/game-notifications/1/read").header("Authorization",token))
                    .andExpect(status().isForbidden());
            assertEquals(0,jdbc.queryForObject("select count(*) from classroom_notices where user_id=?",Integer.class,id));
        } else {
            notices.andExpect(status().isOk()).andExpect(jsonPath("$[0].kind").value("MAINTENANCE"));
        }
        mvc.perform(get("/api/admin/settings").session(admin)).andExpect(status().isOk());
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",false),200);
        mvc.perform(get("/api/game/me/state").header("Authorization",token)).andExpect(status().isOk());
    }

    @Test void maintenanceRequiresReasonAndDoesNotInventAnEndTime() throws Exception {
        var admin=login("admin@algoventure.edu","Admin@Test123");
        jdbc.update("UPDATE system_settings SET maintenance=true,maintenance_reason=NULL,maintenance_started_at=NULL WHERE id=1");
        mvc.perform(get("/api/maintenance")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.reason").isNotEmpty())
                .andExpect(jsonPath("$.startedAt").isEmpty());
        jdbc.update("UPDATE system_settings SET maintenance=false WHERE id=1");
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",true),400);
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",true,"maintenanceReason"," "),400);
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",true,"maintenanceReason","Upgrade","maintenanceEstimatedEndAt",OffsetDateTime.now().minusHours(1).toString()),400);
        var saved=read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",true,"maintenanceReason","Upgrade"),200);
        assertNull(saved.path("maintenanceState").path("estimatedEndAt").asText(null));
        var retried=read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("maintenance",true,"maintenanceReason","Upgrade"),200);
        assertEquals(saved.path("maintenanceState"),retried.path("maintenanceState"));
        var topics=read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("topicNames",Map.of("queue","Queue Lab")),200);
        assertTrue(topics.path("maintenance").asBoolean());
        mvc.perform(put("/api/admin/settings").session(login("instructor@algoventure.edu","Instructor@Test123")).with(csrf()).contentType("application/json").content("{\"maintenance\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test void platformNameIsOfficialAndLegacyDatabaseNameIsNotOverwritten() throws Exception {
        var admin=login("admin@algoventure.edu","Admin@Test123");
        jdbc.update("UPDATE system_settings SET platform_name='Legacy brand' WHERE id=1");
        assertEquals("AlgoVenture",read(get("/api/admin/settings").session(admin),null,200).path("platformName").asText());
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("platformName","Renamed"),400);
        read(put("/api/admin/settings").session(admin).with(csrf()),Map.of("platformName","Legacy brand","topicNames",Map.of("queue","Queue QA")),200);
        assertEquals("Legacy brand",jdbc.queryForObject("SELECT platform_name FROM system_settings WHERE id=1",String.class));
    }

    private JsonNode create(MockHttpSession admin,String role) throws Exception {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        return read(post("/api/admin/users").session(admin).with(csrf()),Map.of("email","availability-"+suffix+"@example.test",
                "username","availability_"+suffix,"name","Maintenance QA", "password",PASSWORD,"role",role,"status","Active"),201);
    }
    private String userState(MockHttpSession admin,String id) throws Exception {
        for(var user:read(get("/api/admin/users").session(admin),null,200)) if(id.equals(user.path("id").asText())) return user.path("status").asText();
        throw new AssertionError("User missing");
    }
    private void access(MockHttpSession admin,String id,String action,int status) throws Exception {read(put("/api/admin/users/"+id+"/"+action).session(admin).with(csrf()),null,status);}
    private String token(JsonNode user) throws Exception {return "Bearer "+read(post("/api/game/auth/login"),Map.of("email",user.path("email").asText(),"password",PASSWORD),200).path("token").asText();}
    private MockHttpSession login(String email,String password) throws Exception {
        return (MockHttpSession)mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password",password))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    private JsonNode read(MockHttpServletRequestBuilder request,Object body,int expected) throws Exception {
        if(body!=null)request.contentType("application/json").content(json.writeValueAsString(body));
        String content=mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return content.isEmpty()?json.nullNode():json.readTree(content);
    }
}
