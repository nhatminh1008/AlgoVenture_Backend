package edu.algoventure.leaderboard;

import edu.algoventure.cache.RedisAvailability;
import edu.algoventure.cache.RedisCacheProperties;
import edu.algoventure.dto.response.LeaderboardEntryResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

@Service
@RequiredArgsConstructor
public class LeaderboardService {
    private final LeaderboardSource source;
    private final LeaderboardRedisStore redis;
    private final LeaderboardProjection projection;
    private final RedisAvailability availability;
    private final RedisCacheProperties properties;
    private final MeterRegistry meters;
    private final PlatformTransactionManager transactions;
    private final ReentrantLock fallbackLock = new ReentrantLock();
    private volatile Snapshot snapshot;

    private record Snapshot(String week, long until, List<LeaderboardSource.Player> players) {}

    public LeaderboardResponse get(String user, String period) {
        if (inWriteTransaction()) return databaseResponse(user, period, Instant.now(), true);
        // Empty SUPPORTS scopes can retain a JDBC connection. Suspend them before Redis and
        // REQUIRES_NEW.
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return tx.execute(status -> read(user, period));
    }

    private LeaderboardResponse read(String user, String period) {
        Instant now = Instant.now();
        // Preserve read-your-writes without scanning every player's completion history.
        boolean pending =
                properties.isEnabled() && !inWriteTransaction() && projection.hasPending(user);
        if (availability.available()
                && !inWriteTransaction()
                && (!pending || projection.syncPlayer(user))) {
            try {
                var result = redis.read(user, period, now);
                if (result == null && projection.reconcile())
                    result = redis.read(user, period, now);
                if (result != null) {
                    meters.counter(
                                    "algoventure.cache.requests",
                                    "domain",
                                    "leaderboard",
                                    "result",
                                    "hit")
                            .increment();
                    availability.success();
                    return result;
                }
            } catch (RuntimeException error) {
                availability.failure();
            }
        }
        meters.counter("algoventure.cache.requests", "domain", "leaderboard", "result", "miss")
                .increment();
        return databaseResponse(user, period, now, pending);
    }

    private LeaderboardResponse databaseResponse(
            String user, String period, Instant now, boolean forceFresh) {
        // A pending award must bypass the snapshot. If another request is rebuilding
        // it, answer directly from PostgreSQL without blocking or dropping the read.
        var players = properties.isEnabled() && !forceFresh ? trySnapshot(now) : null;
        var standings = players == null ? source.standings(user, period, now)
                : snapshotStandings(players, user, period);
        var entries = new ArrayList<LeaderboardEntryResponse>();
        LeaderboardEntryResponse player = null;
        for (var p : standings) {
            var entry =
                    new LeaderboardEntryResponse(
                            p.id(), p.name(), p.avatar(), p.avatarImage(), "#a6e6d1", 0,
                            p.id().equals(user), p.score(), p.rank());
            if (p.rank() <= LeaderboardSource.PAGE_SIZE) entries.add(entry);
            if (entry.isPlayer()) player = entry;
        }
        return new LeaderboardResponse(List.copyOf(entries), player, period);
    }

    private List<LeaderboardSource.Standing> snapshotStandings(
            List<LeaderboardSource.Player> players, String user, String period) {
        var ordered =
                players.stream()
                        .sorted(
                                Comparator.<LeaderboardSource.Player>comparingLong(
                                                p ->
                                                        "weekly".equals(period)
                                                                ? p.weekly()
                                                                : p.allTime())
                                        .reversed()
                                        .thenComparing(LeaderboardSource.Player::id))
                        .toList();
        var standings = new ArrayList<LeaderboardSource.Standing>();
        for (int i = 0; i < ordered.size(); i++) {
            var p = ordered.get(i);
            if (i < LeaderboardSource.PAGE_SIZE || p.id().equals(user))
                standings.add(
                        new LeaderboardSource.Standing(
                                p.id(), p.name(), p.avatar(), p.avatarImage(),
                                "weekly".equals(period) ? p.weekly() : p.allTime(), i + 1));
        }
        return standings;
    }

    private static boolean inWriteTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private List<LeaderboardSource.Player> trySnapshot(Instant now) {
        Snapshot old = snapshot;
        String week = LeaderboardPeriod.week(now);
        if (old != null
                && old.week().equals(week)
                && old.until() > System.nanoTime()) return old.players();
        if (!fallbackLock.tryLock()) return null;
        try {
            old = snapshot;
            if (old != null
                    && old.week().equals(week)
                    && old.until() > System.nanoTime()) return old.players();
            var data = source.all(now);
            snapshot =
                    new Snapshot(
                            week,
                            System.nanoTime() + properties.getFallbackTtl().toNanos(),
                            List.copyOf(data));
            return data;
        } finally {
            fallbackLock.unlock();
        }
    }
}
