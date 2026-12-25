package edu.algoventure.account;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.SubProtocolCapable;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class AccountStream extends TextWebSocketHandler implements SubProtocolCapable {
    record Grant(String user, long version, Instant until) {}
    record Snapshot(int status, long version, String revision, long personal, UUID notice) {}

    private final JdbcTemplate jdbc;
    private final AccountMetrics metrics;
    private final Map<WebSocketSession, Grant> sessions = new ConcurrentHashMap<>();

    public AccountStream(JdbcTemplate jdbc, MeterRegistry meters, AccountMetrics metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
        meters.gauge("algoventure.account.websocket.active", sessions, Map::size);
    }

    @Override public List<String> getSubProtocols() { return List.of("av1"); }

    Grant consume(UUID ticket) {
        return jdbc.query("""
                DELETE FROM game_stream_tickets WHERE id=? AND expires_at>now() AND token_until>now()
                RETURNING account_id,auth_version,token_until
                """, rs -> rs.next() ? new Grant(rs.getString(1), rs.getLong(2), rs.getTimestamp(3).toInstant()) : null,
                ticket);
    }

    @Override public void afterConnectionEstablished(WebSocketSession socket) {
        socket.setTextMessageSizeLimit(128);
        var grant = (Grant) socket.getAttributes().get("grant");
        sessions.put(socket, grant);
        // Closing the registration race: a transition could have committed after ticket issuance.
        refresh(List.of(socket));
    }

    @Override public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        sessions.remove(socket);
    }

    @Override protected void handleTextMessage(WebSocketSession socket, TextMessage message) throws IOException {
        var grant = sessions.get(socket);
        String value = message.getPayload();
        if (grant == null || !value.startsWith("ack:") || !grant.until().isAfter(Instant.now())) {
            close(socket, CloseStatus.POLICY_VIOLATION);
            return;
        }
        try {
            jdbc.update("""
                    UPDATE account_outbox e SET notice_read_at=now()
                    FROM app_users u WHERE e.event_id=? AND e.account_id=? AND e.account_id=u.id
                      AND e.event_type='AccountReactivated' AND e.notice_read_at IS NULL
                       AND NOT EXISTS (SELECT 1 FROM account_outbox later WHERE later.account_id=u.id
                           AND later.auth_version>e.auth_version)
                      AND u.auth_version=? AND u.status=0
                    """, UUID.fromString(value.substring(4)), grant.user(), grant.version());
        } catch (IllegalArgumentException malformed) {
            close(socket, CloseStatus.BAD_DATA);
        }
    }

    // Close only pre-transition sockets on this node. Other nodes and missed callbacks
    // catch up from PostgreSQL during reconciliation, including a rapid disable/enable.
    @TransactionalEventListener
    public void accountChanged(AccountOutbox.Committed event) {
        sessions.forEach((socket, grant) -> {
            if (!grant.user().equals(event.accountId()) || grant.version() >= event.version()) return;
            synchronized (socket) {
                if (!sessions.remove(socket, grant)) return;
                String reason = event.change() == AccountOutbox.Change.AccountDeactivated ? "deactivated" : "revoked";
                close(socket, new CloseStatus(4001, reason));
            }
        });
    }

    // Each gateway reads the same durable state for its own sessions. A disconnected node
    // cannot consume another node's notification. One query per batch, not per player.
    @Scheduled(fixedDelayString = "${app.account.stream-delay:2000}")
    public void reconcile() {
        var current = List.copyOf(sessions.keySet());
        for (int i = 0; i < current.size(); i += 500)
            refresh(current.subList(i, Math.min(i + 500, current.size())));
    }

    @Scheduled(fixedDelay = 60000)
    public void clean() {
        jdbc.update("DELETE FROM game_stream_tickets WHERE expires_at <= now()");
        jdbc.update("""
                DELETE FROM account_outbox WHERE occurred_at < now()-interval '30 days'
                  AND mail_status IN ('sent','superseded')
                  AND (event_type='AccountDeactivated' OR notice_read_at IS NOT NULL)
                """);
    }

    private void refresh(List<WebSocketSession> batch) {
        var ids = batch.stream().map(sessions::get).filter(java.util.Objects::nonNull).map(Grant::user).distinct().toArray(String[]::new);
        if (ids.length == 0) return;
        Map<String, Snapshot> states = new java.util.HashMap<>();
        jdbc.query("""
                SELECT u.id,u.status,u.auth_version,
                    (SELECT string_agg(revision::text, '-' ORDER BY domain) FROM shared_cache_versions),
                    COALESCE((SELECT revision FROM game_stream_revisions WHERE account_id=u.id),0),
                    (SELECT e.event_id FROM account_outbox e WHERE e.account_id=u.id
                       AND e.event_type='AccountReactivated' AND e.notice_read_at IS NULL
                       AND NOT EXISTS (SELECT 1 FROM account_outbox later WHERE later.account_id=u.id
                           AND later.auth_version>e.auth_version)
                       ORDER BY e.auth_version DESC LIMIT 1)
                FROM app_users u WHERE u.id=ANY(?)
                """, rs -> {
                    states.put(rs.getString(1), new Snapshot(rs.getInt(2), rs.getLong(3),
                            rs.getString(4), rs.getLong(5), rs.getObject(6, UUID.class)));
                }, (Object) ids);
        for (var socket : batch) {
            var grant = sessions.get(socket);
            if (grant == null) continue;
            var state = states.get(grant.user());
            synchronized (socket) {
                if (sessions.get(socket) != grant) continue;
                if (!socket.isOpen()) {
                    sessions.remove(socket);
                    continue;
                }
                if (state == null || state.status() != 0 || state.version() != grant.version()
                        || !grant.until().isAfter(Instant.now())) {
                    sessions.remove(socket);
                    String reason = state != null && state.status() == 3 ? "deactivated" : "revoked";
                    close(socket, new CloseStatus(4001, reason));
                    continue;
                }
                String notice = state.notice() == null ? "" : state.notice().toString();
                try {
                    socket.sendMessage(new TextMessage("state:" + state.revision() + ":" + state.personal() + ":" + notice));
                } catch (IOException | IllegalStateException disconnected) {
                    metrics.sendFailures.increment();
                    sessions.remove(socket);
                    close(socket, CloseStatus.SERVER_ERROR);
                }
            }
        }
    }

    private void close(WebSocketSession socket, CloseStatus status) {
        try { socket.close(status); }
        catch (IOException | IllegalStateException disconnected) { metrics.closeFailures.increment(); }
    }
}
