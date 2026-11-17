package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import edu.algoventure.security.RegistrationProofs;
import org.springframework.mock.web.MockHttpSession;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(properties = {
    "spring.mail.host=localhost",
    "app.auth.password-reset.from=verification@example.test",
    "app.auth.password-reset.public-url=http://127.0.0.1:5173/",
    "app.auth.registration.verification-url=http://127.0.0.1:5174/verify-email",
    "app.auth.registration.otp-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmailRegistrationIntegrationTest {
    private static final String PATH = "/api/auth/registrations";
    private static final String PASSWORD = "Registration@Test123";
    private static final Pattern OTP = Pattern.compile("(?m)^Mã xác thực AlgoVenture của bạn là ([0-9]{6})");
    private static final Pattern LINK = Pattern.compile(
            "http://127[.]0[.]0[.]1:5174/verify-email#registrationId=([0-9a-f-]{36})&token=([A-Za-z0-9_-]{43})");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean JavaMailSender mail;
    private final BlockingQueue<SimpleMailMessage> inbox = new LinkedBlockingQueue<>();

    @BeforeEach
    void captureMail() {
        doAnswer(call -> {
            inbox.add(call.getArgument(0));
            return null;
        }).when(mail).send(any(SimpleMailMessage.class));
    }

    @Test
    void verifiesOtpOnceAndIgnoresClientRoleAndStatus() throws Exception {
        String email = freshEmail();
        var challenge = start(email);
        var proof = receive(email, challenge.id());
        assertEquals(0, accountCount(email));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM email_registrations WHERE otp_mac=? OR link_hash=?",
                Integer.class, proof.otp(), proof.token()));
        String otpMac = jdbc.queryForObject("SELECT otp_mac FROM email_registrations WHERE id=?", String.class, challenge.id());
        assertNotNull(otpMac);
        assertTrue(otpMac.matches("[a-f0-9]{64}"));

        postJson(PATH + "/verify", Map.of("registrationId", challenge.id(), "otp", proof.otp(),
                "fullName", "Verified Learner", "password", "Registration123"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("ký tự đặc biệt")));
        assertEquals(0, accountCount(email));

        var verified = body(verify(challenge.id(), "otp", proof.otp()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("learner")).andExpect(jsonPath("$.token").doesNotExist()));
        assertEquals(1, accountCount(email));
        assertNotEquals(PASSWORD, jdbc.queryForObject("SELECT password_hash FROM app_users WHERE email=?", String.class, email));
        verify(challenge.id(), "otp", proof.otp()).andExpect(status().isBadRequest());
        verify(challenge.id(), "token", proof.token()).andExpect(status().isBadRequest());
        var portalSession = (MockHttpSession) postJson("/api/auth/login",
                Map.of("email", email, "password", PASSWORD)).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/admin/users").session(portalSession)).andExpect(status().isForbidden());
        mvc.perform(get("/api/instructor/classes").session(portalSession)).andExpect(status().isForbidden());
        mvc.perform(post("/api/game/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(verified.path("userId").asText()))
                .andExpect(jsonPath("$.role").value("LEARNER"));
    }

    @Test
    void enforcesCooldownAttemptLimitAndResendInvalidatesPreviousProofs() throws Exception {
        String email = freshEmail();
        var challenge = start(email);
        var old = receive(email, challenge.id());
        postJson(PATH + "/" + challenge.id() + "/resend", null).andExpect(status().isTooManyRequests());
        String wrong = old.otp().equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) verify(challenge.id(), "otp", wrong).andExpect(status().isBadRequest());
        verify(challenge.id(), "otp", old.otp()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Bạn đã vượt quá số lần thử. Vui lòng gửi lại mã."));

        jdbc.update("UPDATE email_registrations SET issued_at=issued_at-interval '61 seconds' WHERE id=?", challenge.id());
        postJson(PATH + "/" + challenge.id() + "/resend", null).andExpect(status().isAccepted());
        var current = receive(email, challenge.id());
        assertNotEquals(old.otp(), current.otp());
        assertNotEquals(old.token(), current.token());
        verify(challenge.id(), "otp", old.otp()).andExpect(status().isBadRequest());
        verify(challenge.id(), "token", old.token()).andExpect(status().isBadRequest());
        verify(challenge.id(), "token", current.token()).andExpect(status().isCreated());
        verify(challenge.id(), "otp", current.otp()).andExpect(status().isBadRequest());
    }

    @Test
    void expiresProofAndRejectsExistingAccountsAndInvalidInputs() throws Exception {
        String email = freshEmail();
        var challenge = start(email);
        var proof = receive(email, challenge.id());
        jdbc.update("UPDATE email_registrations SET expires_at=CURRENT_TIMESTAMP-interval '1 second' WHERE id=?", challenge.id());
        verify(challenge.id(), "token", proof.token()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Mã hoặc liên kết xác thực đã hết hạn. Vui lòng gửi lại mã."));
        assertEquals(0, accountCount(email));

        postJson(PATH, Map.of("email", "admin@algoventure.edu")).andExpect(status().isConflict());
        postJson(PATH, Map.of("email", "not-an-email")).andExpect(status().isBadRequest());
        postJson(PATH, Map.of()).andExpect(status().isBadRequest());
        postJson(PATH + "/verify", Map.of("registrationId", challenge.id(), "otp", proof.otp(), "password", PASSWORD))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.fullName").exists());
        postJson(PATH + "/verify", Map.of("registrationId", challenge.id(), "otp", proof.otp(),
                "fullName", "QA", "password", "too-short"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.password").exists());
        postJson(PATH + "/verify", Map.of("registrationId", challenge.id(), "otp", proof.otp(),
                "token", proof.token(), "fullName", "QA", "password", PASSWORD)).andExpect(status().isBadRequest());
        mvc.perform(post(PATH).contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email)))).andExpect(status().isForbidden());
    }

    @Test
    void rateLimitsSendsAndClosesLegacyRegistrationWhenVerifiedRegistrationIsEnabled() throws Exception {
        String email = freshEmail();
        start(email);
        for (int i = 0; i < 5; i++) postJson(PATH, Map.of("email", email)).andExpect(status().isTooManyRequests());
        assertEquals(5, jdbc.queryForObject(
                "SELECT attempts FROM email_registration_rate_limits WHERE bucket_key=? ORDER BY window_start DESC LIMIT 1",
                Integer.class, "send-email:" + RegistrationProofs.hash(email)));
        mvc.perform(post("/api/game/auth/register").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "fullName", "QA", "password", PASSWORD))))
                .andExpect(status().isForbidden());
        assertEquals(0, accountCount(email));
    }

    @Test
    void simultaneousProofsCreateOnlyOneAccount() throws Exception {
        String email = freshEmail();
        var challenge = start(email);
        var proof = receive(email, challenge.id());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var otp = executor.submit(() -> verify(challenge.id(), "otp", proof.otp()).andReturn().getResponse().getStatus());
            var link = executor.submit(() -> verify(challenge.id(), "token", proof.token()).andReturn().getResponse().getStatus());
            assertEquals(List.of(201, 400),
                    Stream.of(otp.get(12, TimeUnit.SECONDS), link.get(12, TimeUnit.SECONDS)).sorted().toList());
        }
        assertEquals(1, accountCount(email));
    }

    private Challenge start(String email) throws Exception {
        var response = body(postJson(PATH, Map.of("email", email)).andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.maskedEmail").value("r***@example.test"))
                .andExpect(jsonPath("$.resendAfterSeconds").value(60))
                .andExpect(jsonPath("$.otp").doesNotExist()).andExpect(jsonPath("$.token").doesNotExist()));
        return new Challenge(UUID.fromString(response.path("registrationId").asText()));
    }

    private Proof receive(String email, UUID registrationId) throws Exception {
        var message = inbox.poll(8, TimeUnit.SECONDS);
        assertNotNull(message);
        assertArrayEquals(new String[]{email}, message.getTo());
        var otp = OTP.matcher(message.getText());
        var link = LINK.matcher(message.getText());
        assertTrue(otp.find());
        assertTrue(link.find());
        assertEquals(registrationId.toString(), link.group(1));
        return new Proof(otp.group(1), link.group(2));
    }

    private ResultActions verify(UUID id, String type, String value) throws Exception {
        return postJson(PATH + "/verify", Map.of("registrationId", id, type, value, "fullName", "Verified Learner",
                "password", PASSWORD, "role", "admin", "status", "Deactive"));
    }

    private ResultActions postJson(String path, Object body) throws Exception {
        var request = post(path).with(csrf()).with(req -> {
            req.setRemoteAddr("192.0.2." + ((Thread.currentThread().threadId() % 200) + 1));
            return req;
        });
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return mvc.perform(request);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private int accountCount(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM app_users WHERE email=?", Integer.class, email);
    }

    private String freshEmail() {
        return "registration-" + UUID.randomUUID() + "@example.test";
    }

    private record Challenge(UUID id) {}
    private record Proof(String otp, String token) {}
}
