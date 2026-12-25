package edu.algoventure.leaderboard;

import edu.algoventure.cache.RedisAvailability;
import edu.algoventure.cache.RedisCacheProperties;
import edu.algoventure.dto.response.LeaderboardEntryResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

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
        if (inWriteTransaction()) return response(source.all(Instant.now()), user, period);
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
        return response(fallback(now, pending), user, period);
    }

    private LeaderboardResponse response(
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
                                        .thenComparingLong(p -> "weekly".equals(period)
                                                ? p.weeklyMs() : p.allTimeMs())
                                        .thenComparing(LeaderboardSource.Player::id))
                        .toList();
        var entries = new ArrayList<LeaderboardEntryResponse>();
        LeaderboardEntryResponse player = null;
        for (int i = 0; i < ordered.size(); i++) {
            var p = ordered.get(i);
            var entry =
                    new LeaderboardEntryResponse(
                            p.id(),
                            p.name(),
                            p.avatar(),
                            p.avatarImage(),
                            "#a6e6d1",
                            0,
                            p.id().equals(user),
                            "weekly".equals(period) ? p.weekly() : p.allTime(),
                            i + 1);
            if (i < 100) entries.add(entry);
            if (entry.isPlayer()) player = entry;
        }
        return new LeaderboardResponse(List.copyOf(entries), player, period);
    }

    private static boolean inWriteTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    }

    private List<LeaderboardSource.Player> fallback(Instant now, boolean forceFresh) {
        if (!properties.isEnabled() || inWriteTransaction()) return source.all(now);
        Snapshot old = snapshot;
        String week = LeaderboardPeriod.week(now);
        if (!forceFresh
                && old != null
                && old.week().equals(week)
                && old.until() > System.nanoTime()) return old.players();
        if (!fallbackLock.tryLock())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Leaderboard is refreshing; retry shortly");
        try {
            old = snapshot;
            if (!forceFresh
                    && old != null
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
