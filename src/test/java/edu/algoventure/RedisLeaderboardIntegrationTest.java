package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import edu.algoventure.cache.*;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.leaderboard.*;
import edu.algoventure.service.GameStageScores;

import io.micrometer.core.instrument.MeterRegistry;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@SpringBootTest(properties = {"app.redis.enabled=true", "app.redis.scheduling-enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "ALGOVENTURE_REDIS_TEST", matches = "true")
class RedisLeaderboardIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired LeaderboardSource source;
    @Autowired GameStageScores officialScores;
    @Autowired LeaderboardProjection projection;
    @Autowired LeaderboardRedisStore store;
    @Autowired LeaderboardService boards;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisCacheProperties properties;
    @Autowired RedisAvailability availability;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MeterRegistry meters;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    String prefix;

    @BeforeEach
    void before() {
        prefix = "rit-" + UUID.randomUUID().toString().substring(0, 8) + "-";
        availability.success();
        assertEquals("PONG", redis.getConnectionFactory().getConnection().ping());
    }

    @AfterEach
    void after() {
        jdbc.update("delete from completion_records where user_id like ?", prefix + "%");
        jdbc.update("delete from learning_attempts where user_id like ?", prefix + "%");
        jdbc.update("delete from app_users where id like ?", prefix + "%");
        jdbc.update("delete from leaderboard_outbox where user_id like ?", prefix + "%");
        availability.success();
        projection.reconcile();
    }

    String player(String suffix) {
        String id = prefix + suffix;
        jdbc.update(
                """
insert into app_users(id,email,name,password_hash,role,status,auth_version,joined,game_id,display_name,avatar)
values (?,?,?,'unused',2,0,0,now(),nextval('app_users_game_id_seq'),?,'fox')
""",
                id,
                id + "@example.test",
                id,
                id);
        return id;
    }

    void complete(String id, String lesson, int stage, Instant at) {
        stageScore(id, lesson, stage, 100, at, true, UUID.randomUUID().toString());
    }

    void stageScore(
            String id,
            String lesson,
            int stage,
            int points,
            Instant at,
            boolean ranked,
            String attempt) {
        jdbc.update(
                "INSERT INTO"
                    + " learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status)"
                    + " VALUES (?,?,?,'{}',?,'completed') ON CONFLICT DO NOTHING",
                id,
                attempt,
                lesson,
                Timestamp.from(at));
        jdbc.update(
                "INSERT INTO"
                    + " game_stage_scores(user_id,client_attempt_id,lesson_id,stage,time_score,stars,"
                    + "valid_moves,verified_errors,terminal,ranked,earned_at) VALUES"
                    + " (?,?,?,?,?,?,1,0,true,?,?) ON CONFLICT DO NOTHING",
                id,
                attempt,
                lesson,
                stage,
                points,
                LessonTiming.starsForScore(points),
                ranked,
                Timestamp.from(at));
    }

    void drain() {
        availability.success();
        for (int i = 0; i < 100 && projection.pending() > 0; i++) assertTrue(projection.drain());
        assertEquals(0, projection.pending());
    }

    @Test
    void oneBatchLoadsScoresOnceAndRemovesInactivePlayers() {
        String first = player("first"), second = player("second"), removed = player("removed");
        assertTrue(projection.reconcile());
        drain();
        complete(first, "linear", 1, Instant.now());
        complete(second, "bubble", 1, Instant.now());
        jdbc.update("update app_users set status=3 where id=?", removed);
        var reads = meters.counter("algoventure.leaderboard.source.queries", "scope", "player");
        double before = reads.count();
        assertTrue(projection.drain());
        assertEquals(before + 1, reads.count());
        assertEquals(0, projection.pending());
        assertEquals(100, store.read(first, "all-time", Instant.now()).getPlayer().getScore());
        assertEquals(100, store.read(second, "weekly", Instant.now()).getPlayer().getScore());
        assertNull(store.read(removed, "all-time", Instant.now()).getPlayer());
    }

    @Test
    void top100PersonalOutsideTopAndTiesKeepAscendingId() {
        var ids = new ArrayList<String>();
        for (int i = 0; i < 125; i++) ids.add(player(String.format("%03d", i)));
        assertTrue(projection.reconcile());
        var result = store.read(ids.get(124), "all-time", Instant.now());
        assertEquals(100, result.getEntries().size());
        for (int i = 1; i < result.getEntries().size(); i++) {
            var previous = result.getEntries().get(i - 1);
            var next = result.getEntries().get(i);
            assertTrue(
                    previous.getScore() > next.getScore()
                            || previous.getScore() == next.getScore()
                                    && previous.getId().compareTo(next.getId()) < 0);
        }
        assertTrue(result.getPlayer().getRank() >= 125);
        assertEquals(0, result.getPlayer().getScore());
        assertTrue(result.getPlayer().isPlayer());
        assertFalse(result.getEntries().getFirst().isPlayer());
        assertEquals(
                ids.get(0), store.read(ids.get(0), "all-time", Instant.now()).getPlayer().getId());
    }

    @Test
    void verifiedStageBestsFollowCurrentMainAndFilterWeekBeforeMaximum() {
        String id = player("stages");
        Instant monday = LeaderboardPeriod.start(Instant.now());
        stageScore(
                id,
                "linked-list",
                1,
                900,
                monday.minusSeconds(60),
                true,
                UUID.randomUUID().toString());
        stageScore(
                id,
                "linked-list",
                2,
                600,
                monday.plusSeconds(30),
                true,
                UUID.randomUUID().toString());
        assertEquals(1500, source.player(id, Instant.now()).allTime());
        assertEquals(600, source.player(id, Instant.now()).weekly());
        stageScore(
                id,
                "linked-list",
                3,
                800,
                monday.plusSeconds(60),
                true,
                UUID.randomUUID().toString());
        stageScore(
                id,
                "linked-list",
                1,
                100,
                monday.plusSeconds(60),
                true,
                UUID.randomUUID().toString());
        stageScore(
                id,
                "linked-list",
                2,
                200,
                monday.plusSeconds(60),
                true,
                UUID.randomUUID().toString());
        stageScore(
                id,
                "linked-list",
                2,
                1000,
                monday.plusSeconds(60),
                false,
                UUID.randomUUID().toString());
        assertEquals(2300, source.player(id, Instant.now()).allTime());
        assertEquals(1500, source.player(id, Instant.now()).weekly());
        assertEquals(
                officialScores.leaderboard(Instant.EPOCH).get(id),
                source.player(id, Instant.now()).allTime());
        assertEquals(
                officialScores.leaderboard(monday).get(id),
                source.player(id, Instant.now()).weekly());
        assertTrue(projection.reconcile());
        assertEquals(1500, store.read(id, "weekly", Instant.now()).getPlayer().getScore());
    }

    @Test
    void replayedStageAndNewPersonalBestNeverAddTheSameStageTwice() {
        String id = player("best");
        String attempt = UUID.randomUUID().toString();
        stageScore(id, "linear", 1, 700, Instant.now(), true, attempt);
        stageScore(id, "linear", 1, 700, Instant.now(), true, attempt);
        stageScore(id, "linear", 1, 500, Instant.now(), true, UUID.randomUUID().toString());
        assertTrue(projection.reconcile());
        assertEquals(700, boards.get(id, "all-time").getPlayer().getScore());
        stageScore(id, "linear", 1, 900, Instant.now(), true, UUID.randomUUID().toString());
        drain();
        assertEquals(900, boards.get(id, "all-time").getPlayer().getScore());
        jdbc.update("DELETE FROM game_stage_scores WHERE user_id=? AND time_score=900", id);
        drain();
        assertEquals(700, boards.get(id, "all-time").getPlayer().getScore());
    }

    @Test
    void historicalCompletionWithoutVerifiedStageScoreDoesNotInventRankingPoints() {
        String id = player("legacy");
        jdbc.update(
                "INSERT INTO"
                    + " completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)"
                    + " VALUES (?,?, 'linear',1,now(),true,false)",
                UUID.randomUUID().toString(),
                id);
        assertEquals(0, source.player(id, Instant.now()).allTime());
    }

    @Test
    void duplicateCompletionAndConcurrentAwardsNeverDoubleCount() throws Exception {
        String id = player("duplicate");
        complete(id, "linear", 1, Instant.now());
        complete(id, "linear", 1, Instant.now());
        assertTrue(projection.reconcile());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> complete(id, "binary", 1, Instant.now()));
            var b = pool.submit(() -> complete(id, "bubble", 1, Instant.now()));
            a.get();
            b.get();
        }
        drain();
        assertEquals(300, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
        drain();
        assertEquals(300, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void rollbackDoesNotEmitOutboxOrPublishUncommittedScores() {
        String id = player("rollback");
        assertTrue(projection.reconcile());
        drain();
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        tx -> {
                            complete(id, "linear", 1, Instant.now());
                            assertEquals(100, boards.get(id, "all-time").getPlayer().getScore());
                            assertEquals(
                                    0,
                                    store.read(id, "all-time", Instant.now())
                                            .getPlayer()
                                            .getScore());
                            tx.setRollbackOnly();
                        });
        assertEquals(0, projection.pending());
        assertEquals(0, source.player(id, Instant.now()).allTime());
    }

    @Test
    void deactiveRoleAndProfileChangesSynchronizeWithoutChangingAwards() {
        String id = player("profile");
        complete(id, "linear", 1, Instant.now());
        assertTrue(projection.reconcile());
        drain();
        jdbc.update("update app_users set display_name='Tên mới' where id=?", id);
        drain();
        assertEquals("Tên mới", store.read(id, "all-time", Instant.now()).getPlayer().getName());
        jdbc.update("update app_users set status=3 where id=?", id);
        drain();
        assertNull(store.read(id, "all-time", Instant.now()).getPlayer());
        jdbc.update("update app_users set status=0,role=1 where id=?", id);
        drain();
        assertNull(store.read(id, "all-time", Instant.now()).getPlayer());
        jdbc.update("update app_users set role=2 where id=?", id);
        drain();
        assertEquals(100, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void delayedOldDeliveryCannotOverwriteANewerAbsoluteScore() {
        String id = player("order");
        assertTrue(projection.reconcile());
        String generation = store.generation(Instant.now());
        long old =
                jdbc.queryForObject("select nextval('cache_projection_revision_seq')", Long.class);
        long recent =
                jdbc.queryForObject("select nextval('cache_projection_revision_seq')", Long.class);
        store.apply(
                id,
                new LeaderboardSource.Player(id, "New", "fox", null, 300, 300),
                Instant.now(),
                generation,
                recent);
        store.apply(
                id,
                new LeaderboardSource.Player(id, "Old", "fox", null, 100, 100),
                Instant.now(),
                generation,
                old);
        assertEquals(300, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void missingAndCorruptedRedisProjectionRebuildsFromPostgres() {
        String id = player("rebuild");
        complete(id, "linear", 1, Instant.now());
        assertTrue(projection.reconcile());
        String base = store.pointer(Instant.now()) + ":" + store.generation(Instant.now());
        redis.delete(base + ":all-time");
        assertNull(store.read(id, "all-time", Instant.now()));
        assertEquals(100, boards.get(id, "all-time").getPlayer().getScore());
        base = store.pointer(Instant.now()) + ":" + store.generation(Instant.now());
        redis.opsForZSet().add(base + ":all-time", id, -9000);
        assertTrue(projection.reconcile());
        assertEquals(100, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void networkFailureRetainsOutboxAndRecoversWithoutLosingAward() {
        String id = player("outage");
        complete(id, "linear", 1, Instant.now());
        long pending = projection.pending();
        var config = new RedisStandaloneConfiguration("127.0.0.1", 63792);
        var client =
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(100)).build();
        var factory = new LettuceConnectionFactory(config, client);
        factory.afterPropertiesSet();
        factory.start();
        try {
            var bad = new StringRedisTemplate(factory);
            var status = new RedisAvailability(properties, meters);
            var broken =
                    new LeaderboardProjection(
                            jdbc,
                            source,
                            new LeaderboardRedisStore(bad, properties, json),
                            status,
                            transactions,
                            meters);
            assertFalse(broken.drain());
            assertEquals(pending, projection.pending());
            assertEquals(100, source.player(id, Instant.now()).allTime());
            assertFalse(status.available());
        } finally {
            factory.destroy();
        }
        drain();
        assertEquals(100, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void apiKeepsExistingContractAndAuthentication() throws Exception {
        String id = player("api");
        jdbc.update(
                "update app_users set password_hash=? where id=?",
                passwords.encode("Learner@Test123"),
                id);
        boolean enabled =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "select enabled from feature_toggles where id='leaderboard'",
                                Boolean.class));
        jdbc.update("update feature_toggles set enabled=true where id='leaderboard'");
        try {
            assertTrue(projection.reconcile());
            mvc.perform(get("/api/game/leaderboard")).andExpect(status().isUnauthorized());
            var login =
                    mvc.perform(
                                    post("/api/game/auth/login")
                                            .contentType("application/json")
                                            .content(
                                                    json.writeValueAsString(
                                                            Map.of(
                                                                    "email",
                                                                    id + "@example.test",
                                                                    "password",
                                                                    "Learner@Test123"))))
                            .andExpect(status().isOk())
                            .andReturn();
            String token =
                    "Bearer "
                            + json.readTree(login.getResponse().getContentAsString())
                                    .path("token")
                                    .asText();
            mvc.perform(get("/api/game/leaderboard").header("Authorization", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.period").value("weekly"))
                    .andExpect(jsonPath("$.player.id").value(id))
                    .andExpect(jsonPath("$.player.isPlayer").value(true));
        } finally {
            jdbc.update("update feature_toggles set enabled=? where id='leaderboard'", enabled);
        }
    }

    @Test
    void crashAfterRedisWriteBeforeAckIsSafeToReplay() {
        String id = player("crash");
        assertTrue(projection.reconcile());
        drain();
        complete(id, "linear", 1, Instant.now());
        var failingStore =
                new LeaderboardRedisStore(redis, properties, json) {
                    @Override
                    public void apply(
                            String uid,
                            LeaderboardSource.Player p,
                            Instant now,
                            String generation,
                            long revision) {
                        super.apply(uid, p, now, generation, revision);
                        throw new IllegalStateException("Simulated crash before PostgreSQL ack");
                    }
                };
        var failing =
                new LeaderboardProjection(
                        jdbc, source, failingStore, availability, transactions, meters);
        assertFalse(failing.drain());
        assertTrue(projection.pending() > 0);
        assertEquals(100, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
        drain();
        assertEquals(100, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void eventArrivingDuringProjectionIsNotAcknowledgedByAnOlderWorker() {
        String id = player("race");
        assertTrue(projection.reconcile());
        drain();
        complete(id, "linear", 1, Instant.now());
        var once = new AtomicBoolean();
        var concurrentStore =
                new LeaderboardRedisStore(redis, properties, json) {
                    @Override
                    public void apply(
                            String uid,
                            LeaderboardSource.Player p,
                            Instant now,
                            String generation,
                            long revision) {
                        super.apply(uid, p, now, generation, revision);
                        if (once.compareAndSet(false, true)) {
                            try (var pool = Executors.newSingleThreadExecutor()) {
                                pool.submit(() -> complete(id, "binary", 1, Instant.now()))
                                        .get(5, TimeUnit.SECONDS);
                            } catch (Exception error) {
                                throw new AssertionError(error);
                            }
                        }
                    }
                };
        var concurrent =
                new LeaderboardProjection(
                        jdbc, source, concurrentStore, availability, transactions, meters);
        assertTrue(concurrent.drain());
        assertTrue(projection.pending() > 0, "A newer outbox revision must remain pending");
        drain();
        assertEquals(200, store.read(id, "all-time", Instant.now()).getPlayer().getScore());
    }

    @Test
    void currentPlayerSeesCommittedPointsWithoutWaitingForTheScheduledWorker() {
        String id = player("own-write");
        assertTrue(projection.reconcile());
        drain();
        complete(id, "linear", 1, Instant.now());
        assertTrue(projection.hasPending(id));
        assertEquals(100, boards.get(id, "all-time").getPlayer().getScore());
        assertFalse(projection.hasPending(id));
    }
}
