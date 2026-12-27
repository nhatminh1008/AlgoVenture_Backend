package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import edu.algoventure.cache.RedisAvailability;
import edu.algoventure.cache.RedisCacheProperties;
import edu.algoventure.dto.response.LeaderboardEntryResponse;
import edu.algoventure.leaderboard.LeaderboardPeriod;
import edu.algoventure.leaderboard.LeaderboardProjection;
import edu.algoventure.leaderboard.LeaderboardRedisStore;
import edu.algoventure.leaderboard.LeaderboardService;
import edu.algoventure.leaderboard.LeaderboardSource.Player;
import edu.algoventure.leaderboard.LeaderboardSource;

import io.micrometer.core.instrument.MeterRegistry;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "app.redis.enabled=false")
@ActiveProfiles("test")
@Transactional
@Import(PersistenceFixture.class)
class PostgresLeaderboardIntegrationTest {
    @Autowired LeaderboardService boards;
    @Autowired LeaderboardSource source;
    @Autowired JdbcTemplate jdbc;
    @Autowired PersistenceFixture db;
    @Autowired MeterRegistry meters;
    @Autowired PlatformTransactionManager transactions;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentPendingReadsUsePostgresWhenRedisIsDown() throws Exception {
        var properties = new RedisCacheProperties();
        properties.setEnabled(true);
        var projection = mock(LeaderboardProjection.class);
        when(projection.hasPending(anyString())).thenReturn(true);
        var redis = mock(LeaderboardRedisStore.class);
        var board = new LeaderboardService(source, redis, projection, mock(RedisAvailability.class),
                properties, meters, transactions);
        var barrier = new CyclicBarrier(2);
        var pages = meters.counter("algoventure.leaderboard.source.queries", "scope", "standings");
        var full = meters.counter("algoventure.leaderboard.source.queries", "scope", "all");
        double before = pages.count(), beforeFull = full.count();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var reads = List.of("one", "two").stream().map(user -> executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return board.get(user, "weekly");
            })).toList();
            for (var read : reads) assertNotNull(read.get(15, TimeUnit.SECONDS).getEntries());
        }
        assertEquals(before + 2, pages.count());
        assertEquals(beforeFull, full.count());
        verifyNoInteractions(redis);
        verify(projection, never()).syncPlayer(anyString());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentReadsDoNotWaitForANewSnapshotWhenRedisIsDown() throws Exception {
        var rebuilding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var delayed = mock(LeaderboardSource.class, org.mockito.AdditionalAnswers.delegatesTo(source));
        doAnswer(call -> {
            rebuilding.countDown();
            assertTrue(release.await(15, TimeUnit.SECONDS));
            return source.all(call.getArgument(0));
        }).when(delayed).all(any(Instant.class));
        var properties = new RedisCacheProperties();
        properties.setEnabled(true);
        var board = new LeaderboardService(delayed, mock(LeaderboardRedisStore.class),
                mock(LeaderboardProjection.class), mock(RedisAvailability.class), properties, meters, transactions);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> board.get("one", "weekly"));
            try {
                assertTrue(rebuilding.await(10, TimeUnit.SECONDS));
                var second = executor.submit(() -> board.get("two", "all-time"));
                assertNotNull(second.get(10, TimeUnit.SECONDS).getEntries());
                verify(delayed).standings(eq("two"), eq("all-time"), any(Instant.class));
                assertFalse(first.isDone());
            } finally {
                release.countDown();
            }
            assertNotNull(first.get(10, TimeUnit.SECONDS).getEntries());
            verify(delayed, times(1)).all(any(Instant.class));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void ordinaryReadsUseTheBoundedQueryInsteadOfRebuildingTheWholeBoard() {
        String metric = "algoventure.leaderboard.source.queries";
        var page = meters.counter(metric, "scope", "standings");
        var full = meters.counter(metric, "scope", "all");
        double pagesBefore = page.count(), fullBefore = full.count();
        boards.get(UUID.randomUUID().toString(), "weekly");
        assertEquals(pagesBefore + 1, page.count());
        assertEquals(fullBefore, full.count());
    }

    @Test
    void postgresReturnsOnlyTheTopHundredAndTheCallersExactRank() {
        String prefix = "lb-" + UUID.randomUUID().toString().substring(0, 8) + "-";
        jdbc.update("""
                INSERT INTO app_users(id,email,name,password_hash,role,status,auth_version,joined,
                                      game_id,display_name,avatar)
                SELECT ? || lpad(n::text,3,'0'), ? || n || '@example.test', 'Learner', 'unused',
                       2,0,0,now(),nextval('app_users_game_id_seq'),'Player ' || n,'fox'
                FROM generate_series(1,105) n
                """, prefix, prefix);
        Instant now = Instant.now();
        var monday = LeaderboardPeriod.start(now).atOffset(ZoneOffset.UTC);
        String scored = prefix + "001";
        db.stageScore(scored, "bubble", 1, 900, monday.minusSeconds(1));
        db.stageScore(scored, "bubble", 1, 300, monday);
        db.stageScore(scored, "bubble", 1, 200, monday);
        db.stageScore(scored, "selection", 1, 400, monday);

        // Same transaction as the inserts. Compare both periods to the Redis rebuild's input.
        var players = source.all(now);
        String outside = prefix + "105";
        for (String period : List.of("weekly", "all-time")) {
            boolean weekly = period.equals("weekly");
            var expected = players.stream()
                    .sorted(Comparator.<Player>comparingLong(p -> weekly ? p.weekly() : p.allTime())
                            .reversed().thenComparing(Player::id))
                    .map(Player::id).toList();
            assertEquals(101, source.standings(outside, period, now).size());
            var result = boards.get(outside, period);
            assertEquals(expected.subList(0, 100),
                    result.getEntries().stream().map(LeaderboardEntryResponse::getId).toList());
            assertEquals(outside, result.getPlayer().getId());
            assertEquals(expected.indexOf(outside) + 1, result.getPlayer().getRank());
            assertTrue(result.getPlayer().isPlayer());
            assertEquals(0, result.getPlayer().getScore());
            assertTrue(result.getEntries().stream().noneMatch(LeaderboardEntryResponse::isPlayer));

            String last = expected.get(99);
            assertEquals(100, source.standings(last, period, now).size());
            var inside = boards.get(last, period);
            assertEquals(inside.getEntries().getLast(), inside.getPlayer());
            assertEquals(100, inside.getPlayer().getRank());
            assertEquals(weekly ? 700 : 1300, boards.get(scored, period).getPlayer().getScore());
            assertNull(boards.get(prefix + "absent", period).getPlayer());
        }
    }
}
