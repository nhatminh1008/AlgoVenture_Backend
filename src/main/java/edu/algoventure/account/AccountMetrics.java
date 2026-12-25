package edu.algoventure.account;

import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class AccountMetrics {
    private static final String PREFIX = "algoventure.account.";
    private static final long CACHE_NANOS = TimeUnit.SECONDS.toNanos(15);

    private final JdbcTemplate jdbc;
    final Counter sendFailures;
    final Counter closeFailures;
    final Counter smtpFailures;
    final Counter workerFailures;
    private final Counter snapshotFailures;
    private Snapshot snapshot;
    private long sampledAt;

    AccountMetrics(JdbcTemplate jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        sendFailures = meters.counter(PREFIX + "websocket.send.failures");
        closeFailures = meters.counter(PREFIX + "websocket.close.failures");
        smtpFailures = meters.counter(PREFIX + "mail.send.failures");
        workerFailures = meters.counter(PREFIX + "mail.worker.failures");
        snapshotFailures = meters.counter(PREFIX + "outbox.snapshot.failures");
        meters.gauge(PREFIX + "outbox.pending", this, m -> m.current().pending());
        meters.gauge(PREFIX + "outbox.sending", this, m -> m.current().sending());
        meters.gauge(PREFIX + "outbox.oldest.seconds", this, m -> m.current().oldestSeconds());
        meters.gauge(PREFIX + "mail.failed", this, m -> m.current().failed());
    }

    private record Snapshot(double pending, double sending, double oldestSeconds, double failed) {
        static final Snapshot UNAVAILABLE = new Snapshot(Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }

    // Read once per scrape window, not on every heartbeat or once for each gauge.
    // These are database-wide gauges: never sum them across application replicas.
    private synchronized Snapshot current() {
        if (snapshot != null && System.nanoTime() - sampledAt < CACHE_NANOS) return snapshot;
        try {
            snapshot = jdbc.queryForObject("""
                    SELECT count(*) FILTER (WHERE mail_status='pending'),
                           count(*) FILTER (WHERE mail_status='sending'),
                           greatest(0, extract(epoch FROM now() -
                               (min(occurred_at) FILTER (WHERE mail_status IN ('pending','sending'))))),
                           count(*) FILTER (WHERE mail_status='failed')
                    FROM account_outbox
                    WHERE mail_status IN ('pending','sending','failed')
                    """, (rs, row) -> new Snapshot(rs.getLong(1), rs.getLong(2), rs.getDouble(3), rs.getLong(4)));
        } catch (DataAccessException unavailable) {
            snapshotFailures.increment();
            snapshot = Snapshot.UNAVAILABLE;
        }
        sampledAt = System.nanoTime();
        return snapshot;
    }
}
