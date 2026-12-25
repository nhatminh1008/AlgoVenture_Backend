package edu.algoventure.account;

import edu.algoventure.security.JwtTokenService;
import edu.algoventure.service.AdminService;
import edu.algoventure.service.AccountService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import edu.algoventure.PasswordResetIntegrationTest.SmtpInbox;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.mail.host=127.0.0.1", "app.auth.password-reset.from=no-reply@example.test",
        "app.auth.password-reset.public-url=http://localhost:5173", "app.account.mail-delay=3600000",
        "app.account.stream-delay=250"
})
@ActiveProfiles("test")
class AccountStreamIntegrationTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired AccountService accounts;
    @Autowired AdminService admin;
    @Autowired JwtTokenService jwt;
    @Autowired AccountMailWorker mail;
    @Autowired MeterRegistry meters;
    @Autowired TransactionTemplate transactions;
    @MockitoBean JavaMailSender smtp;

    private String learner() {
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO app_users(id,email,name,password_hash,role,status)
                VALUES (?,?,?, ?,2,0)
                """, id, id + "@example.test", "Stream test", "disabled-test-password");
        return id;
    }

    private String token(String id) { return jwt.issueToken(accounts.byId(id)).getToken(); }

    private String ticket(HttpClient http, String token, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/game/me/account-ticket"))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        var result = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, result.statusCode(), result.body());
        return expected == 200 ? new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result.body()).path("ticket").asText() : "";
    }

    private static class Client implements WebSocket.Listener {
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            frames.add(data.toString());
            ws.request(1);
            return null;
        }
        @Override public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            closed.complete(code);
            return null;
        }
        String next() throws Exception {
            var frame = frames.poll(6, TimeUnit.SECONDS);
            assertNotNull(frame);
            return frame;
        }
    }

    private WebSocket connect(HttpClient http, String ticket, Client listener) throws Exception {
        return http.newWebSocketBuilder().subprotocols("av1", "ticket." + ticket)
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/game/account-stream"), listener)
                .get(6, TimeUnit.SECONDS);
    }

    @Test
    void outboxGaugesDistinguishWaitingInFlightAndTerminalFailures() {
        transactions.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var account = learner();
            db.update("""
                    INSERT INTO account_outbox(event_id,account_id,auth_version,event_type,occurred_at,mail_status)
                    SELECT gen_random_uuid(),?,v,'AccountDeactivated',now()-age,delivery
                    FROM (VALUES (1, interval '45 seconds', 'pending'), (2, interval '5 seconds', 'sending'),
                                 (3, interval '3 hours', 'failed'), (4, interval '1 day', 'sent'))
                         AS fixture(v,age,delivery)
                    """, account);
            // Use an independent scrape window instead of waiting for the production gauge TTL.
            var local = new SimpleMeterRegistry();
            try {
                var metrics = new AccountMetrics(db, local);
                assertEquals(1d, local.get("algoventure.account.outbox.pending").gauge().value());
                assertEquals(1d, local.get("algoventure.account.outbox.sending").gauge().value());
                assertEquals(45d, local.get("algoventure.account.outbox.oldest.seconds").gauge().value(), 0.01);
                assertEquals(1d, local.get("algoventure.account.mail.failed").gauge().value());
                assertEquals(0d, local.get("algoventure.account.outbox.snapshot.failures").counter().count());
                java.lang.ref.Reference.reachabilityFence(metrics); // Micrometer holds gauge targets weakly.
            } finally {
                local.close();
            }
        });
    }

    @Test
    void onlyAffectedSessionsCloseAndNoticeSurvivesReconnectUntilAcknowledged() throws Exception {
        var activeSockets = meters.get("algoventure.account.websocket.active").gauge();
        double before = activeSockets.value();
        String a = learner(), b = learner();
        var actor = new UsernamePasswordAuthenticationToken("admin@algoventure.edu", null,
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
        try (var http = HttpClient.newHttpClient(); var inbox = new SmtpInbox()) {
            String old = token(a);
            String oneTime = ticket(http, old, 200);
            var one = new Client();
            var two = new Client();
            var other = new Client();
            assertThrows(ExecutionException.class, () -> connect(http, UUID.randomUUID().toString(), new Client()));
            var unused = ticket(http, old, 200);
            var first = connect(http, oneTime, one);
            assertEquals("av1", first.getSubprotocol());
            assertTrue(one.next().startsWith("state:"));
            assertThrows(ExecutionException.class, () -> connect(http, oneTime, new Client()));
            var second = connect(http, ticket(http, old, 200), two);
            var unaffected = connect(http, ticket(http, token(b), 200), other);
            assertTrue(two.next().endsWith(":"));
            assertTrue(other.next().endsWith(":"));
            assertEquals(before + 3, activeSockets.value());
            transactions.executeWithoutResult(tx -> {
                admin.deactivateUser(actor, a);
                tx.setRollbackOnly();
            });
            assertEquals(0, db.queryForObject("SELECT count(*) FROM account_outbox WHERE account_id=?", Integer.class, a));
            admin.deactivateUser(actor, a);
            assertEquals(4001, one.closed.get(6, TimeUnit.SECONDS));
            assertEquals(4001, two.closed.get(6, TimeUnit.SECONDS));
            assertEquals(before + 1, activeSockets.value());
            ticket(http, old, 403);
            admin.reactivateUser(actor, a);
            ticket(http, old, 401);
            var stale = new Client();
            var rejected = connect(http, unused, stale);
            assertEquals(4001, stale.closed.get(6, TimeUnit.SECONDS));
            assertTrue(stale.frames.isEmpty());
            rejected.abort();
            assertFalse(other.closed.isDone());
            String current = token(a);
            var replay = new Client();
            var offline = connect(http, ticket(http, current, 200), replay);
            var frame = replay.next();
            db.update("INSERT INTO game_stream_revisions(account_id) VALUES (?) ON CONFLICT (account_id) DO UPDATE SET revision=game_stream_revisions.revision+1", a);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(6)).until(() ->
                    replay.frames.stream().anyMatch(next -> !next.equals(frame)));
            var id = UUID.fromString(frame.substring(frame.lastIndexOf(':') + 1));
            offline.abort();
            unaffected.sendText("ack:" + id, true).join();
            var fresh = new Client();
            var active = connect(http, ticket(http, current, 200), fresh);
            assertTrue(fresh.next().endsWith(":" + id));
            active.sendText("ack:" + id, true).join();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(() ->
                    db.queryForObject("SELECT notice_read_at IS NOT NULL FROM account_outbox WHERE event_id=?", Boolean.class, id));
            assertTrue(other.next().endsWith(":"));
            for (var socket : java.util.List.of(first, second, active, unaffected)) socket.abort();

            // Real SMTP transport, loopback only. Reject the first attempt before retrying.
            var local = new JavaMailSenderImpl();
            local.setHost("127.0.0.1");
            local.setPort(inbox.port());
            local.setDefaultEncoding("UTF-8");
            doThrow(new MailSendException("Local simulated outage")).doAnswer(call -> {
                local.send((SimpleMailMessage) call.getArgument(0));
                return null;
            }).when(smtp).send(any(SimpleMailMessage.class));
            var failures = meters.get("algoventure.account.mail.send.failures").counter();
            double initialFailures = failures.count();
            assertTrue(mail.deliverOne());
            assertEquals(initialFailures + 1, failures.count());
            assertFalse(mail.deliverOne(), "reactivation must wait for the earlier mail");
            assertEquals("pending", db.queryForObject(
                    "SELECT mail_status FROM account_outbox WHERE account_id=? AND mail_attempts=1", String.class, a));
            db.update("UPDATE account_outbox SET mail_due=now() WHERE account_id=? AND mail_attempts=1", a);
            assertTrue(mail.deliverOne());
            assertTrue(mail.deliverOne());
            assertFalse(mail.deliverOne());
            var disabled = inbox.receiveMessage();
            var enabled = inbox.receiveMessage();
            assertTrue(disabled.getSubject().contains("vô hiệu hóa"));
            assertTrue(enabled.getSubject().contains("kích hoạt lại"));
            for (var message : java.util.List.of(disabled, enabled))
                assertEquals(a + "@example.test", message.getAllRecipients()[0].toString());
            assertEquals(2, db.queryForObject(
                    "SELECT count(*) FROM account_outbox WHERE account_id=? AND mail_status='sent'", Integer.class, a));
        } finally {
            db.update("DELETE FROM audit_events WHERE target_account_id IN (?,?)", a,b);
            db.update("DELETE FROM app_users WHERE id IN (?,?)", a,b);
        }
    }
}
