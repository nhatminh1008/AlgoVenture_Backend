package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.dto.request.BubbleEventRequest;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.service.AuthRateLimiter;
import java.time.Instant;
import java.util.ArrayList;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import edu.algoventure.security.OtpProofs;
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
    @Autowired AuthRateLimiter rateLimiter;
    @MockitoBean JavaMailSender mail;
    private final BlockingQueue<SimpleMailMessage> inbox = new LinkedBlockingQueue<>();
    private final String remoteAddress = testAddress();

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

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 5, 7})
    void newLearnerKeepsGuestBubbleProgressAndOnlyThatLearnerCanUploadTheTrial(int completedLevels) throws Exception {
        UUID trial = UUID.randomUUID();
        String email = freshEmail();
        var challenge = start(email);
        var proof = receive(email, challenge.id());
        var verified = body(postJson(PATH + "/verify", Map.of("registrationId", challenge.id(), "otp", proof.otp(),
                "fullName", "Edited Guest Name", "password", PASSWORD,
                "guestTrial", Map.of("id", trial, "completedLevels", completedLevels)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.guestBubbleTrialId").value(trial.toString())));
        String token = gameLogin(email);
        List<String> levels = new ArrayList<>(List.of("easy"));
        if ((completedLevels & 2) != 0) levels.add("medium");
        if ((completedLevels & 4) != 0) levels.add("hard");
        mvc.perform(get("/api/game/me/state").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.profile.name").value("Edited Guest Name"))
                .andExpect(jsonPath("$.completed.bubble").value(true))
                .andExpect(jsonPath("$.mapEasyPassedLessonIds[0]").value("bubble"))
                .andExpect(jsonPath("$.unlockedLessonIds[1]").value("selection"))
                .andExpect(jsonPath("$.unlockedTopicIds").isEmpty())
                .andExpect(jsonPath("$.bubbleDifficulties", org.hamcrest.Matchers.contains(levels.toArray(String[]::new))))
                .andExpect(jsonPath("$.guestBubbleTrialId").value(trial.toString()));

        String otherEmail = freshEmail();
        var other = start(otherEmail);
        var otherProof = receive(otherEmail, other.id());
        postJson(PATH + "/verify", Map.of("registrationId", other.id(), "otp", otherProof.otp(),
                "fullName", "Edited Guest Name", "password", PASSWORD,
                "guestTrial", Map.of("id", trial, "completedLevels", 7)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.guestBubbleTrialId").doesNotExist());
        String otherToken = gameLogin(otherEmail);
        mvc.perform(get("/api/game/me/state").header("Authorization", otherToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bubbleDifficulties").isEmpty())
                .andExpect(jsonPath("$.mapEasyPassedLessonIds").isEmpty())
                .andExpect(jsonPath("$.unlockedLessonIds", org.hamcrest.Matchers.contains("bubble")))
                .andExpect(jsonPath("$.guestBubbleTrialId").doesNotExist());

        UUID attempt = UUID.randomUUID();
        var input = List.of(4, 1, 3, 2, 5);
        var trace = new BubbleTrace(input);
        var events = new ArrayList<BubbleEventRequest>();
        while (!trace.done()) {
            var event = bubbleEvent(events.size() + 1, "move");
            event.setInputMethod("mouse");
            event.setItemId(trace.items().get(trace.pair()).getId());
            event.setTargetIndex(trace.pair() + 1);
            event.setBefore(trace.snapshot());
            trace.move(event.getItemId(), event.getTargetIndex());
            events.add(event);
        }
        events.add(bubbleEvent(events.size() + 1, "completed"));
        String upload = json.writeValueAsString(Map.ofEntries(Map.entry("schemaVersion", 1), Map.entry("engineVersion", "bubble-v1"),
                Map.entry("lessonId", "bubble"), Map.entry("mode", "play"), Map.entry("source", "map"),
                Map.entry("difficulty", "easy"), Map.entry("input", input), Map.entry("startedAt", Instant.now()),
                Map.entry("guestTrialId", trial), Map.entry("events", events)));
        String url = "/api/game/me/learning-attempts/" + attempt;
        mvc.perform(put(url).header("Authorization", otherToken).contentType("application/json").content(upload))
                .andExpect(status().isNotFound());
        for (int retry = 0; retry < 2; retry++)
            mvc.perform(put(url).header("Authorization", token).contentType("application/json").content(upload))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.acknowledgedSequence").value(events.size()))
                    .andExpect(jsonPath("$.newlyUnlockedTopicId").doesNotExist());

        String userId = verified.path("userId").asText();
        assertEquals(events.size(), jdbc.queryForObject("SELECT count(*) FROM learning_interactions WHERE user_id=? AND client_attempt_id=?",
                Integer.class, userId, attempt.toString()));
        assertEquals("guest_import", jdbc.queryForObject("""
                SELECT evaluation::jsonb ->> 'inputProvenance' FROM learning_interactions
                WHERE user_id = ? AND client_attempt_id = ? AND sequence_no = 1
                """, String.class, userId, attempt.toString()));
        mvc.perform(post("/api/game/me/completions").header("Authorization", token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("clientAttemptId", attempt, "lessonId", "bubble", "stage", 1))))
                .andExpect(status().isBadRequest());
    }

    private String gameLogin(String email) throws Exception {
        var login = body(mvc.perform(post("/api/game/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isOk()));
        return "Bearer " + login.path("token").asText();
    }

    private static BubbleEventRequest bubbleEvent(int sequence, String kind) {
        var event = new BubbleEventRequest();
        event.setSequence(sequence);
        event.setEventId(UUID.randomUUID());
        event.setKind(kind);
        event.setOccurredAt(Instant.now());
        event.setElapsedMs(sequence * 100);
        return event;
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
                "SELECT attempts FROM auth_rate_limits WHERE flow='registration' AND bucket_key=? ORDER BY window_start DESC LIMIT 1",
                Integer.class, "send-email:" + OtpProofs.hash(email)));
        mvc.perform(post("/api/game/auth/register").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("email", email, "fullName", "QA", "password", PASSWORD))))
                .andExpect(status().isForbidden());
        assertEquals(0, accountCount(email));
    }

    @Test
    void registrationAndResetCapTheSameBucketIndependently() {
        String source = freshEmail();
        rateLimiter.checkRegistration("send", source, 1);
        assertThrows(ApplicationException.class, () -> rateLimiter.checkRegistration("send", source, 1));
        rateLimiter.checkPasswordReset("send", source, 2);
        rateLimiter.checkPasswordReset("send", source, 2);
        assertThrows(ApplicationException.class, () -> rateLimiter.checkPasswordReset("send", source, 2));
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
            req.setRemoteAddr(remoteAddress);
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

    private static String testAddress() {
        long suffix = UUID.randomUUID().getLeastSignificantBits();
        return String.format("2001:db8:%04x:%04x:%04x::1", (suffix >>> 32) & 0xffff,
                (suffix >>> 16) & 0xffff, suffix & 0xffff);
    }

    private record Challenge(UUID id) {}
    private record Proof(String otp, String token) {}
}
