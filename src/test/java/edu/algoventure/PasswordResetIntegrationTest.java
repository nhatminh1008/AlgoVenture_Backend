package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.Session;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.io.IOException;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
    "app.auth.password-reset.enabled=true",
    "spring.mail.host=127.0.0.1",
    "spring.mail.properties[mail.smtp.auth]=false",
    "spring.mail.properties[mail.smtp.starttls.enable]=false",
    "spring.mail.properties[mail.smtp.starttls.required]=false",
    "app.auth.password-reset.from=no-reply@example.test",
    "app.auth.password-reset.public-url=http://127.0.0.1:5173/",
    "app.auth.password-reset.otp-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordResetIntegrationTest {
  private static final String OLD_PASSWORD = "Learner@Test123";
  private static final String NEW_PASSWORD = "ĐổiMậtKhẩu@Test123";
  private static final String REQUEST = "/api/auth/password-reset-requests";
  private static final String RESET = "/api/auth/password-resets";
  private static final String OTP_REQUEST = "/api/auth/password-reset-otp-requests";
  private static final String OTP_RESEND = "/api/auth/password-reset-otp-resends";
  private static final String OTP_VERIFY = "/api/auth/password-reset-otp-verifications";
  private static final String GAME_AUTH = "/api/game/auth";
  private static final Pattern OTP = Pattern.compile("Mã đặt lại mật khẩu AlgoVenture của bạn là ([0-9]{6})");
  private static final Pattern LINK = Pattern.compile(
      "http://127[.]0[.]0[.]1:5173/#reset-token=([A-Za-z0-9_-]{43})");
  private static final SmtpInbox SMTP = new SmtpInbox();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;

  @DynamicPropertySource
  static void smtpPort(DynamicPropertyRegistry registry) {
    registry.add("spring.mail.port", SMTP::port);
  }

  @AfterAll
  static void closeInbox() throws Exception {
    SMTP.close();
  }

  @Test
  void gameEmailChangeVerifiesCurrentMailboxBeforeRequestingCodeForNewMailbox() throws Exception {
    var learner = register();
    var other = register();
    String newEmail = "changed-" + UUID.randomUUID() + "@example.test";
    String username = "player_" + learner.id().substring(0, 8);
    mvc.perform(put(GAME_AUTH + "/username").header("Authorization", learner.token())
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("username", username))))
        .andExpect(status().isOk());
    gamePost("/email-change/code-requests", learner.token(), Map.of("email", newEmail))
        .andExpect(status().isBadRequest());
    assertNull(SMTP.inbox.poll(350, TimeUnit.MILLISECONDS));
    var challenge = body(gamePost("/email-change/code-requests", learner.token(), Map.of("email", learner.email()))
        .andExpect(status().isAccepted()));
    String id = challenge.path("challengeId").asText();
    String currentOtp = SMTP.receiveProof(learner.email(),
        Pattern.compile("Mã xác nhận email hiện tại AlgoVenture của bạn là ([0-9]{6})"));
    var newCodeRequest = Map.of("challengeId", id, "email", newEmail);
    gamePost("/email-change/new-code-requests", learner.token(), newCodeRequest).andExpect(status().isBadRequest());
    String wrongOtp = currentOtp.equals("000000") ? "000001" : "000000";
    gamePost("/email-change/code-verifications", learner.token(), Map.of("challengeId", id, "otp", wrongOtp))
        .andExpect(status().isBadRequest());
    gamePost("/email-change/new-code-requests", learner.token(), newCodeRequest).andExpect(status().isBadRequest());
    assertNull(SMTP.inbox.poll(350, TimeUnit.MILLISECONDS));
    var currentProof = Map.of("challengeId", id, "otp", currentOtp);
    gamePost("/email-change/code-verifications", other.token(), currentProof).andExpect(status().isBadRequest());
    gamePost("/email-change/code-verifications", learner.token(), currentProof).andExpect(status().isNoContent());
    gamePost("/email-change/code-verifications", learner.token(), currentProof).andExpect(status().isBadRequest());
    gamePost("/email-change", learner.token(), currentProof).andExpect(status().isBadRequest());
    gamePost("/email-change/new-code-requests", learner.token(), Map.of("challengeId", id, "email", other.email()))
        .andExpect(status().isConflict());
    gamePost("/email-change/new-code-requests", learner.token(), newCodeRequest).andExpect(status().isAccepted());
    String newOtp = SMTP.receiveProof(newEmail,
        Pattern.compile("Mã xác thực email mới AlgoVenture của bạn là ([0-9]{6})"));
    assertNotEquals(currentOtp, newOtp);
    gamePost("/email-change/new-code-requests", learner.token(), newCodeRequest)
        .andExpect(status().isTooManyRequests());
    gamePost("/email-change", learner.token(), currentProof).andExpect(status().isBadRequest());
    gamePost("/login", null, Map.of("email", newEmail, "password", OLD_PASSWORD)).andExpect(status().isUnauthorized());
    var verified = Map.of("challengeId", id, "otp", newOtp);
    gamePost("/email-change", other.token(), verified).andExpect(status().isBadRequest());
    gamePost("/email-change", learner.token(), verified).andExpect(status().isNoContent());
    gamePost("/email-change", learner.token(), verified).andExpect(status().isUnauthorized());
    gamePost("/login", null, Map.of("email", learner.email(), "password", OLD_PASSWORD)).andExpect(status().isUnauthorized());
    var signedIn = body(gamePost("/login", null, Map.of("email", newEmail, "password", OLD_PASSWORD))
        .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(learner.id())));
    mvc.perform(get(GAME_AUTH + "/username").header("Authorization", "Bearer " + signedIn.path("token").asText()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(username));
  }

  @Test
  void gamePasswordChangeRequiresVerifiedOtpAndMatchingConfirmation() throws Exception {
    var learner = register();
    var other = register();
    gamePost("/password-change/code-requests", null, Map.of()).andExpect(status().isUnauthorized());
    gamePost("/change-password", learner.token(), Map.of("currentPassword", OLD_PASSWORD, "newPassword", NEW_PASSWORD))
        .andExpect(status().isBadRequest());
    var challenge = body(gamePost("/password-change/code-requests", learner.token(), Map.of())
        .andExpect(status().isAccepted()));
    String id = challenge.path("challengeId").asText();
    String otp = SMTP.receiveProof(learner.email(), Pattern.compile("Mã đổi mật khẩu AlgoVenture của bạn là ([0-9]{6})"));
    String wrongOtp = otp.equals("000000") ? "000001" : "000000";
    gamePost("/password-change/code-verifications", learner.token(), Map.of("challengeId", id, "otp", wrongOtp))
        .andExpect(status().isBadRequest());
    var proof = Map.of("challengeId", id, "otp", otp);
    var grant = body(gamePost("/password-change/code-verifications", learner.token(), proof).andExpect(status().isOk()));
    gamePost("/password-change/code-verifications", learner.token(), proof).andExpect(status().isBadRequest());
    String token = grant.path("token").asText();
    var change = Map.of("token", token, "newPassword", NEW_PASSWORD, "confirmation", NEW_PASSWORD);
    gamePost("/change-password", other.token(), change).andExpect(status().isBadRequest());
    gamePost("/change-password", learner.token(),
        Map.of("token", token, "newPassword", NEW_PASSWORD, "confirmation", OLD_PASSWORD)).andExpect(status().isBadRequest());
    gamePost("/change-password", learner.token(), change).andExpect(status().isNoContent());
    gamePost("/change-password", learner.token(), change).andExpect(status().isUnauthorized());
    gamePost("/login", null, Map.of("email", learner.email(), "password", OLD_PASSWORD)).andExpect(status().isUnauthorized());
    gamePost("/login", null, Map.of("email", learner.email(), "password", NEW_PASSWORD))
        .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(learner.id()));
  }

  private ResultActions gamePost(String path, String token, Map<String, String> payload) throws Exception {
    var request = post(GAME_AUTH + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload));
    if (token != null) request.header("Authorization", token);
    return mvc.perform(request);
  }

  private JsonNode body(ResultActions response) throws Exception {
    return json.readTree(response.andReturn().getResponse().getContentAsString());
  }

  @Test
  void resetUsesSmtpStoresOnlyHashAndRevokesOldSessionAndJwt() throws Exception {
    var admin = (MockHttpSession) portalLogin("admin@algoventure.edu", "Admin@Test123")
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    String email = "reset-staff-" + UUID.randomUUID() + "@example.test";
    var created = mvc.perform(post("/api/admin/users").session(admin).with(csrf())
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
            "email", email, "name", "Reset instructor", "password", OLD_PASSWORD,
            "role", "instructor", "status", "Active"))))
        .andExpect(status().isCreated()).andReturn();
    String id = json.readTree(created.getResponse().getContentAsString()).path("id").asText();
    var gameLogin = mvc.perform(post("/api/game/auth/login").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", email, "password", OLD_PASSWORD))))
        .andExpect(status().isOk()).andReturn();
    String tokenBeforeReset = "Bearer " + json.readTree(gameLogin.getResponse().getContentAsString()).path("token").asText();
    var session = (MockHttpSession) portalLogin(email, OLD_PASSWORD).andExpect(status().isOk())
        .andReturn().getRequest().getSession(false);
    mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());

    var unknown = request("unknown-" + UUID.randomUUID() + "@example.test").andExpect(status().isAccepted())
        .andReturn().getResponse();
    var known = request(" " + email.toUpperCase(Locale.ROOT) + " ")
        .andExpect(status().isAccepted()).andReturn().getResponse();
    assertEquals(unknown.getContentAsString(), known.getContentAsString());
    assertEquals("no-store", known.getHeader("Cache-Control"));
    String token = SMTP.receiveToken(email);
    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(token.getBytes(StandardCharsets.US_ASCII)));
    assertEquals(hash, jdbc.queryForObject("SELECT token_hash FROM password_reset_tokens WHERE user_id=?",
        String.class, id));
    assertEquals(1800, jdbc.queryForObject(
        "SELECT extract(epoch FROM expires_at - created_at)::int FROM password_reset_tokens WHERE user_id=?",
        Integer.class, id));

    reset(token, "é".repeat(37)).andExpect(status().isBadRequest());
    reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
    reset(token, OLD_PASSWORD).andExpect(status().isBadRequest());
    portalLogin(email, OLD_PASSWORD).andExpect(status().isUnauthorized());
    portalLogin(email, NEW_PASSWORD).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").header("Authorization", tokenBeforeReset)).andExpect(status().isUnauthorized());
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE actor_id=? AND action='auth.password_reset'", Integer.class, id));
  }

  @Test
  void replacementExpiryAndRateLimitUseTheSamePublicResponse() throws Exception {
    var learner = register();
    request(learner.email()).andExpect(status().isAccepted());
    String first = SMTP.receiveToken(learner.email());
    for (int i = 0; i < 4; i++) {
      request(learner.email()).andExpect(status().isAccepted());
      SMTP.receiveToken(learner.email());
    }
    reset(first, NEW_PASSWORD).andExpect(status().isBadRequest());
    request(learner.email()).andExpect(status().isAccepted());
    assertNull(SMTP.inbox.poll(350, TimeUnit.MILLISECONDS));
    assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE user_id=?", Integer.class, learner.id()));

    var other = register();
    request(other.email()).andExpect(status().isAccepted());
    String expired = SMTP.receiveToken(other.email());
    jdbc.update("UPDATE password_reset_tokens SET expires_at=now()-interval '1 second' WHERE user_id=?", other.id());
    reset(expired, NEW_PASSWORD).andExpect(status().isBadRequest());
  }

  @Test
  void smtpFailureIsOpaqueAndAnotherRequestCanSend() throws Exception {
    var learner = register();
    SMTP.reject.set(true);
    try {
      request(learner.email()).andExpect(status().isAccepted());
      assertNotNull(SMTP.rejections.poll(5, TimeUnit.SECONDS));
    } finally {
      SMTP.reject.set(false);
    }
    request(learner.email()).andExpect(status().isAccepted());
    reset(SMTP.receiveToken(learner.email()), NEW_PASSWORD).andExpect(status().isNoContent());
  }

  @Test
  void resetNeedsCsrfAndOnlyOneConcurrentRequestCanConsumeTheToken() throws Exception {
    var learner = register();
    mvc.perform(post(REQUEST).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", learner.email())))).andExpect(status().isForbidden());
    request(learner.email()).andExpect(status().isAccepted());
    String token = SMTP.receiveToken(learner.email());
    mvc.perform(post(RESET).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("token", token, "newPassword", NEW_PASSWORD))))
        .andExpect(status().isForbidden());

    try (var executor = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var attempts = List.of(executor.submit(() -> {
        start.await();
        return reset(token, NEW_PASSWORD).andReturn().getResponse().getStatus();
      }), executor.submit(() -> {
        start.await();
        return reset(token, OLD_PASSWORD).andReturn().getResponse().getStatus();
      }));
      start.countDown();
      assertEquals(List.of(204, 400), List.of(attempts.get(0).get(10, TimeUnit.SECONDS),
          attempts.get(1).get(10, TimeUnit.SECONDS)).stream().sorted().toList());
    }
    assertEquals(1, jdbc.queryForObject("SELECT auth_version FROM app_users WHERE id=?", Integer.class, learner.id()));
  }

  @Test
  void tokenIssuedBeforeAnAccountLockCannotBeUsedAfterReactivation() throws Exception {
    var learner = register();
    request(learner.email()).andExpect(status().isAccepted());
    String token = SMTP.receiveToken(learner.email());
    var admin = (MockHttpSession) portalLogin("admin@algoventure.edu", "Admin@Test123")
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    mvc.perform(put("/api/admin/users/{id}/lock", learner.id()).session(admin).with(csrf()))
        .andExpect(status().isNoContent());
    jdbc.update("UPDATE app_users SET status=0, auth_version=auth_version+1 WHERE id=?", learner.id());
    reset(token, NEW_PASSWORD).andExpect(status().isBadRequest());
  }

  @Test
  void otpIsVerifiedBeforePasswordChangeAndRevokesPortalAndGameSessions() throws Exception {
    var instructor = registerInstructor();
    var session = (MockHttpSession) portalLogin(instructor.email(), OLD_PASSWORD).andExpect(status().isOk())
        .andReturn().getRequest().getSession(false);
    String unknown = "unknown-" + UUID.randomUUID() + "@example.test";
    var unknownResponse = requestOtp(OTP_REQUEST, unknown).andExpect(status().isAccepted()).andReturn().getResponse();
    var knownResponse = requestOtp(OTP_REQUEST, instructor.email()).andExpect(status().isAccepted()).andReturn().getResponse();
    assertEquals(unknownResponse.getContentAsString(), knownResponse.getContentAsString());
    assertEquals("no-store", knownResponse.getHeader("Cache-Control"));
    assertEquals(unknownResponse.getContentAsString(),
        requestOtp(OTP_RESEND, unknown).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
    String otp = SMTP.receiveOtp(instructor.email());
    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE user_id=?",
        Integer.class, instructor.id()));
    String mac = jdbc.queryForObject("SELECT code_mac FROM password_reset_otps WHERE user_id=?", String.class, instructor.id());
    assertNotNull(mac);
    assertTrue(mac.matches("[a-f0-9]{64}"));
    reset(otp, NEW_PASSWORD).andExpect(status().isBadRequest());
    verifyOtp(unknown, otp).andExpect(status().isBadRequest());

    var verified = verifyOtp(instructor.email(), otp).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.expiresAt").exists())
        .andReturn().getResponse();
    String token = json.readTree(verified.getContentAsString()).path("token").asText();
    assertTrue(token.matches("[A-Za-z0-9_-]{43}"));
    assertEquals(300, jdbc.queryForObject(
        "SELECT extract(epoch FROM expires_at - created_at)::int FROM password_reset_tokens WHERE user_id=? AND otp_grant",
        Integer.class, instructor.id()));
    assertNotEquals(token, jdbc.queryForObject("SELECT token_hash FROM password_reset_tokens WHERE user_id=?",
        String.class, instructor.id()));
    verifyOtp(instructor.email(), otp).andExpect(status().isBadRequest());
    request(instructor.email()).andExpect(status().isAccepted());
    String linkToken = SMTP.receiveToken(instructor.email());
    mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
    mvc.perform(get("/api/game/me/state").header("Authorization", instructor.token())).andExpect(status().isOk());

    reset(token, "Ab1!d").andExpect(status().isBadRequest());
    reset(token, "abc12!").andExpect(status().isBadRequest());
    reset(token, "Abc123 ").andExpect(status().isBadRequest());
    reset(token, "Á!" + "é".repeat(35)).andExpect(status().isBadRequest());
    portalLogin(instructor.email(), OLD_PASSWORD).andExpect(status().isOk());
    String minimumValidPassword = "Ábc12!";
    reset(token, minimumValidPassword).andExpect(status().isNoContent());
    reset(token, OLD_PASSWORD).andExpect(status().isBadRequest());
    reset(linkToken, OLD_PASSWORD).andExpect(status().isBadRequest());
    portalLogin(instructor.email(), OLD_PASSWORD).andExpect(status().isUnauthorized());
    portalLogin(instructor.email(), minimumValidPassword).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/game/me/state").header("Authorization", instructor.token())).andExpect(status().isUnauthorized());
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE actor_id=? AND action='auth.password_reset'", Integer.class, instructor.id()));
  }

  @Test
  void limitsWrongOtpAttemptsAndResendWhileKeepingLinkResetAvailable() throws Exception {
    var learner = register();
    request(learner.email()).andExpect(status().isAccepted());
    String linkToken = SMTP.receiveToken(learner.email());
    requestOtp(OTP_REQUEST, learner.email()).andExpect(status().isAccepted());
    String original = SMTP.receiveOtp(learner.email());
    requestOtp(OTP_RESEND, learner.email()).andExpect(status().isAccepted());
    assertNull(SMTP.inbox.poll(350, TimeUnit.MILLISECONDS));

    String wrong = original.equals("000000") ? "111111" : "000000";
    for (int i = 0; i < 5; i++) verifyOtp(learner.email(), wrong).andExpect(status().isBadRequest());
    verifyOtp(learner.email(), original).andExpect(status().isBadRequest());
    assertEquals(5, jdbc.queryForObject("SELECT failed_attempts FROM password_reset_otps WHERE user_id=?",
        Integer.class, learner.id()));

    makeOtpResendAvailable(learner.id());
    requestOtp(OTP_RESEND, learner.email()).andExpect(status().isAccepted());
    String next = SMTP.receiveOtp(learner.email());
    assertNotEquals(original, next);
    verifyOtp(learner.email(), original).andExpect(status().isBadRequest());
    var grant = verifyOtp(learner.email(), next).andExpect(status().isOk()).andReturn().getResponse();
    String grantToken = json.readTree(grant.getContentAsString()).path("token").asText();

    makeOtpResendAvailable(learner.id());
    requestOtp(OTP_RESEND, learner.email()).andExpect(status().isAccepted());
    String latest = SMTP.receiveOtp(learner.email());
    reset(grantToken, NEW_PASSWORD).andExpect(status().isBadRequest());
    reset(linkToken, NEW_PASSWORD).andExpect(status().isNoContent());
    verifyOtp(learner.email(), latest).andExpect(status().isBadRequest());
  }

  @Test
  void enforcesExpiryCsrfAndSingleOtpVerificationUnderConcurrency() throws Exception {
    var learner = register();
    mvc.perform(post(OTP_REQUEST).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", learner.email())))).andExpect(status().isForbidden());
    requestOtp(OTP_REQUEST, learner.email()).andExpect(status().isAccepted());
    String expired = SMTP.receiveOtp(learner.email());
    jdbc.update("UPDATE password_reset_otps SET expires_at=now()-interval '1 second' WHERE user_id=?", learner.id());
    verifyOtp(learner.email(), expired).andExpect(status().isBadRequest());
    makeOtpResendAvailable(learner.id());
    requestOtp(OTP_RESEND, learner.email()).andExpect(status().isAccepted());
    String otp = SMTP.receiveOtp(learner.email());
    mvc.perform(post(OTP_VERIFY).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", learner.email(), "otp", otp)))).andExpect(status().isForbidden());
    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> verifyOtp(learner.email(), otp).andReturn().getResponse());
      var second = executor.submit(() -> verifyOtp(learner.email(), otp).andReturn().getResponse());
      var responses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
      assertEquals(List.of(200, 400), responses.stream().map(response -> response.getStatus()).sorted().toList());
      var success = responses.stream().filter(response -> response.getStatus() == 200).findFirst().orElseThrow();
      String token = json.readTree(success.getContentAsString()).path("token").asText();
      jdbc.update("UPDATE password_reset_tokens SET expires_at=now()-interval '1 second' WHERE user_id=? AND otp_grant", learner.id());
      reset(token, NEW_PASSWORD).andExpect(status().isBadRequest());
    }
  }

  @Test
  void enforcesAccountSendLimitAcrossInitialRequestAndResend() throws Exception {
    var learner = register();
    requestOtp(OTP_REQUEST, learner.email()).andExpect(status().isAccepted());
    SMTP.receiveOtp(learner.email());
    for (int i = 0; i < 4; i++) {
      makeOtpResendAvailable(learner.id());
      requestOtp(OTP_RESEND, learner.email()).andExpect(status().isAccepted());
      SMTP.receiveOtp(learner.email());
    }
    makeOtpResendAvailable(learner.id());
    requestOtp(OTP_REQUEST, learner.email()).andExpect(status().isAccepted());
    assertNull(SMTP.inbox.poll(350, TimeUnit.MILLISECONDS));
    assertEquals(5, jdbc.queryForObject("SELECT sent_in_window FROM password_reset_otps WHERE user_id=?",
        Integer.class, learner.id()));
  }

  private void makeOtpResendAvailable(String userId) {
    jdbc.update("UPDATE password_reset_otps SET issued_at=now()-interval '61 seconds' WHERE user_id=?", userId);
  }

  private ResultActions requestOtp(String endpoint, String email) throws Exception {
    return postOtp(endpoint, Map.of("email", email));
  }

  private ResultActions verifyOtp(String email, String otp) throws Exception {
    return postOtp(OTP_VERIFY, Map.of("email", email, "otp", otp));
  }

  private ResultActions postOtp(String endpoint, Map<String, String> body) throws Exception {
    return mvc.perform(post(endpoint).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body)));
  }

  private Learner registerInstructor() throws Exception {
    var admin = (MockHttpSession) portalLogin("admin@algoventure.edu", "Admin@Test123")
        .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    String email = "otp-staff-" + UUID.randomUUID() + "@example.test";
    var created = mvc.perform(post("/api/admin/users").session(admin).with(csrf())
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
            "email", email, "name", "OTP instructor", "password", OLD_PASSWORD,
            "role", "instructor", "status", "Active"))))
        .andExpect(status().isCreated()).andReturn();
    String id = json.readTree(created.getResponse().getContentAsString()).path("id").asText();
    var login = mvc.perform(post("/api/game/auth/login").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", email, "password", OLD_PASSWORD))))
        .andExpect(status().isOk()).andReturn();
    return new Learner(email, id, "Bearer " + json.readTree(login.getResponse().getContentAsString()).path("token").asText());
  }

  private Learner register() throws Exception {
    String email = "reset-" + UUID.randomUUID() + "@example.test";
    JsonNode result = json.readTree(mvc.perform(post("/api/game/auth/register").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", email, "password", OLD_PASSWORD, "fullName", "Reset learner"))))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    return new Learner(email, result.path("userId").asText(), "Bearer " + result.path("token").asText());
  }

  private ResultActions portalLogin(String email, String password) throws Exception {
    return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", email, "password", password))));
  }

  private ResultActions request(String email) throws Exception {
    return mvc.perform(post(REQUEST).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("email", email))));
  }

  private ResultActions reset(String token, String password) throws Exception {
    return mvc.perform(post(RESET).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("token", token, "newPassword", password))));
  }

  private record Learner(String email, String id, String token) {}

  private static final class SmtpInbox implements AutoCloseable {
    final BlockingQueue<byte[]> inbox = new LinkedBlockingQueue<>();
    final BlockingQueue<Boolean> rejections = new LinkedBlockingQueue<>();
    final AtomicBoolean reject = new AtomicBoolean();
    private final ServerSocket listener;
    private final Thread server;

    SmtpInbox() {
      try {
        listener = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
      } catch (IOException e) {
        throw new IllegalStateException("Could not start test SMTP server", e);
      }
      server = Thread.ofVirtual().start(() -> {
        while (!listener.isClosed()) {
          try (var socket = listener.accept()) {
            socket.setSoTimeout(5000);
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            var output = socket.getOutputStream();
            reply(output, "220 localhost SMTP test");
            String line;
            while ((line = input.readLine()) != null) {
              if (line.equals("QUIT")) {
                reply(output, "221 Closing");
                break;
              } else if (line.equals("DATA")) {
                reply(output, "354 End with a dot");
                var mail = new ByteArrayOutputStream();
                while ((line = input.readLine()) != null && !line.equals(".")) {
                  mail.writeBytes(((line.startsWith("..") ? line.substring(1) : line) + "\r\n")
                      .getBytes(StandardCharsets.US_ASCII));
                }
                if (reject.get()) {
                  reply(output, "550 Test delivery rejection");
                  rejections.add(true);
                } else {
                  reply(output, "250 Accepted");
                  inbox.add(mail.toByteArray());
                }
              } else {
                reply(output, "250 OK");
              }
            }
          } catch (IOException e) {
            if (!listener.isClosed()) throw new IllegalStateException("Test SMTP connection failed", e);
          }
        }
      });
    }

    int port() { return listener.getLocalPort(); }

    String receiveToken(String email) throws Exception {
      return receiveProof(email, LINK);
    }

    String receiveOtp(String email) throws Exception {
      return receiveProof(email, OTP);
    }

    private String receiveProof(String email, Pattern proof) throws Exception {
      var message = receiveMessage();
      assertEquals(email, message.getAllRecipients()[0].toString());
      return readProof(message, proof);
    }

    private MimeMessage receiveMessage() throws Exception {
      byte[] mail = inbox.poll(8, TimeUnit.SECONDS);
      assertNotNull(mail, "Expected mail via loopback SMTP");
      var message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(mail));
      assertEquals("no-reply@example.test", message.getFrom()[0].toString());
      return message;
    }

    private String readProof(MimeMessage message, Pattern proof) throws Exception {
      var match = proof.matcher(message.getContent().toString());
      assertTrue(match.find(), "Expected the reset proof in the email");
      return match.group(1);
    }

    private static void reply(OutputStream output, String line) throws IOException {
      output.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
      output.flush();
    }

    @Override
    public void close() throws Exception {
      listener.close();
      server.join(5000);
    }
  }
}
