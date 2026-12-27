package edu.algoventure.leaderboard;

import edu.algoventure.cache.RedisAvailability;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

@Service
@Slf4j
@RequiredArgsConstructor
public class LeaderboardProjection {
    private static final long LOCK = 6840291361L;
    private final JdbcTemplate jdbc;
    private final LeaderboardSource source;
    private final LeaderboardRedisStore store;
    private final RedisAvailability availability;
    private final PlatformTransactionManager transactions;
    private final MeterRegistry meters;

    private record Event(long id, String userId) {}

    public boolean reconcile() {
        if (!availability.available()) return false;
        return execute(
                () -> {
                    var now = Instant.now();
                    var players = source.all(now);
                    meters.counter("algoventure.leaderboard.drift")
                            .increment(store.differences(players, now));
                    store.rebuild(players, now, revision());
                    meters.counter("algoventure.leaderboard.reconciliations").increment();
                    return true;
                });
    }

    public boolean drain() {
        return drain(null);
    }

    public boolean syncPlayer(String user) {
        return drain(user);
    }

    public boolean hasPending(String user) {
        meters.counter("algoventure.leaderboard.dirty.reads").increment();
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM leaderboard_outbox WHERE user_id=?)",
                        Boolean.class,
                        user));
    }

    private boolean drain(String user) {
        if (!availability.available()) return false;
        return execute(
                () -> {
                    Instant now = Instant.now();
                    String generation = store.generation(now);
                    if (!store.healthy(now, generation)) {
                        store.rebuild(source.all(now), now, revision());
                        generation = store.generation(now);
                    }
                    var events =
                            user == null
                                    ? jdbc.query(
                                            "SELECT revision,user_id FROM leaderboard_outbox ORDER"
                                                + " BY created_at,user_id LIMIT 100",
                                            (rs, n) -> new Event(rs.getLong(1), rs.getString(2)))
                                    : jdbc.query(
                                            "SELECT revision,user_id FROM leaderboard_outbox WHERE"
                                                + " user_id=?",
                                            (rs, n) -> new Event(rs.getLong(1), rs.getString(2)),
                                            user);
                    if (events.isEmpty()) return true;
                    var ids = events.stream().map(Event::userId).toList();
                    var players = new LinkedHashMap<String, LeaderboardSource.Player>();
                    // Missing or disabled accounts must be removed from both boards.
                    ids.forEach(id -> players.put(id, null));
                    source.load(now, ids).forEach(p -> players.put(p.id(), p));
                    long revision = revision();
                    if (ids.size() == 1) store.apply(ids.getFirst(), players.get(ids.getFirst()), now, generation, revision);
                    else store.applyBatch(players, now, generation, revision);
                    // A newer event for the same player must survive the acknowledgement.
                    jdbc.update("""
                            delete from leaderboard_outbox o
                            using unnest(?, ?) as ack(user_id, revision)
                            where o.user_id = ack.user_id and o.revision = ack.revision
                            """, new SqlArrayValue("varchar", ids.toArray()),
                            new SqlArrayValue("bigint", events.stream().map(Event::id).toArray()));
                    meters.counter("algoventure.leaderboard.events").increment(events.size());
                    return true;
                });
    }

    public long pending() {
        return jdbc.queryForObject("SELECT count(*) FROM leaderboard_outbox", Long.class);
    }

    public double lagSeconds() {
        return jdbc.queryForObject(
                "SELECT coalesce(extract(epoch FROM clock_timestamp()-min(created_at)),0) FROM"
                        + " leaderboard_outbox",
                Double.class);
    }

    private long revision() {
        return jdbc.queryForObject("SELECT nextval('cache_projection_revision_seq')", Long.class);
    }

    private boolean execute(Supplier<Boolean> work) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            Boolean result =
                    tx.execute(
                            status -> {
                                if (!Boolean.TRUE.equals(
                                        jdbc.queryForObject(
                                                "SELECT pg_try_advisory_xact_lock(?)",
                                                Boolean.class,
                                                LOCK))) return false;
                                return work.get();
                            });
            if (Boolean.TRUE.equals(result)) availability.success();
            return Boolean.TRUE.equals(result);
        } catch (RuntimeException error) {
            meters.counter("algoventure.leaderboard.sync.errors").increment();
            log.warn(
                    "Leaderboard projection not synchronized ({}); pending work retained",
                    error.getClass().getSimpleName());
            availability.failure();
            return false;
        }
    }
}
