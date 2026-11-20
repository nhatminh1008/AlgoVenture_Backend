package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;

import edu.algoventure.cache.*;
import edu.algoventure.service.*;

import io.micrometer.core.instrument.MeterRegistry;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

@SpringBootTest(properties = {"app.redis.enabled=true", "app.redis.scheduling-enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "ALGOVENTURE_REDIS_TEST", matches = "true")
class RedisSharedCacheIntegrationTest {
    @Autowired VersionedCache cache;
    @Autowired RedisCacheProperties properties;
    @Autowired RedisAvailability availability;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry meters;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AdminService admin;
    @Autowired GameService game;
    @Autowired GameFeatures features;
    @Autowired AchievementService achievements;
    @Autowired CatalogService catalog;
    @Autowired MockMvc mvc;

    @BeforeEach
    void resetAvailability() {
        availability.success();
    }

    VersionedCache secondInstance() {
        return new VersionedCache(redis, availability, properties, json, jdbc, meters);
    }

    MockHttpSession login() throws Exception {
        var result =
                mvc.perform(
                                post("/api/auth/login")
                                        .with(csrf())
                                        .contentType("application/json")
                                        .content(
                                                json.writeValueAsString(
                                                        Map.of(
                                                                "email",
                                                                "admin@algoventure.edu",
                                                                "password",
                                                                "Admin@Test123"))))
                        .andExpect(status().isOk())
                        .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void settingsCommittedThroughAdminApiAreImmediatelyVisibleToGame() throws Exception {
        String previous =
                jdbc.queryForObject(
                        "select platform_name from system_settings where id=1", String.class);
        boolean maintenance =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "select maintenance from system_settings where id=1",
                                Boolean.class));
        try {
            var session = login();
            mvc.perform(get("/api/game/settings")).andExpect(status().isOk());
            mvc.perform(
                            put("/api/admin/settings")
                                    .session(session)
                                    .with(csrf())
                                    .contentType("application/json")
                                    .content(
                                            json.writeValueAsString(
                                                    Map.of(
                                                            "platformName",
                                                            "Redis kiểm thử",
                                                            "maintenance",
                                                            maintenance))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.platformName").value("Redis kiểm thử"));
            mvc.perform(get("/api/game/settings"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.platformName").value("Redis kiểm thử"));
            assertEquals("Redis kiểm thử", admin.settings().getPlatformName());
        } finally {
            jdbc.update("update system_settings set platform_name=? where id=1", previous);
        }
    }

    @Test
    void rollbackAndReadInsideWriteTransactionNeverPublishDraft() {
        String previous = admin.settings().getPlatformName();
        long revision =
                jdbc.queryForObject(
                        "select revision from shared_cache_versions where domain='settings'",
                        Long.class);
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        tx -> {
                            jdbc.update(
                                    "update system_settings set platform_name='Uncommitted' where"
                                            + " id=1");
                            assertEquals("Uncommitted", admin.settings().getPlatformName());
                            tx.setRollbackOnly();
                        });
        assertEquals(
                revision,
                jdbc.queryForObject(
                        "select revision from shared_cache_versions where domain='settings'",
                        Long.class));
        assertEquals(previous, admin.settings().getPlatformName());
    }

    @Test
    void featureAndAchievementChangesHaveNoTtlDelayAcrossInstances() {
        boolean previous = features.enabled("leaderboard");
        String achievement =
                jdbc.queryForObject(
                        "select achievement_id from achievement_availability order by"
                                + " achievement_id limit 1",
                        String.class);
        boolean enabled = achievements.availability().get(achievement);
        try {
            features.list();
            achievements.availability();
            jdbc.update("update feature_toggles set enabled=? where id='leaderboard'", !previous);
            assertEquals(!previous, features.enabled("leaderboard"));
            jdbc.update(
                    "update achievement_availability set enabled=? where achievement_id=?",
                    !enabled,
                    achievement);
            assertEquals(!enabled, achievements.availability().get(achievement));
            var other =
                    secondInstance()
                            .map(
                                    "achievements",
                                    "availability",
                                    Boolean.class,
                                    () -> {
                                        fail("Expected a shared Redis hit");
                                        return null;
                                    });
            assertEquals(!enabled, other.get(achievement));
        } finally {
            jdbc.update("update feature_toggles set enabled=? where id='leaderboard'", previous);
            jdbc.update(
                    "update achievement_availability set enabled=? where achievement_id=?",
                    enabled,
                    achievement);
        }
    }

    @Test
    void lessonRulesCurriculumAndTopicsShareInvalidationAndSerializeCorrectly() throws Exception {
        var session = login();
        JsonNode lessons =
                json.readTree(
                        mvc.perform(get("/api/admin/algorithms").session(session))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        JsonNode bubble = null;
        for (var lesson : lessons) if ("bubble".equals(lesson.path("id").asText())) bubble = lesson;
        assertNotNull(bubble);
        String previous = bubble.path("name").asText();
        try {
            game.lessonRules();
            game.curriculum();
            catalog.algorithmTopics();
            var payload = json.createObjectNode();
            payload.put("name", "Redis Bubble");
            payload.put("difficulty", bubble.path("difficulty").asText());
            payload.put("status", bubble.path("status").asText());
            payload.set("config", bubble.path("config"));
            mvc.perform(
                            put("/api/admin/algorithms/bubble")
                                    .session(session)
                                    .with(csrf())
                                    .contentType("application/json")
                                    .content(json.writeValueAsString(payload)))
                    .andExpect(status().isOk());
            assertEquals(
                    "Redis Bubble",
                    game.lessonRules().stream()
                            .filter(r -> r.getId().equals("bubble"))
                            .findFirst()
                            .orElseThrow()
                            .getName());
            assertEquals(
                    "Redis Bubble",
                    game.curriculum().getLessons().stream()
                            .filter(r -> r.getId().equals("bubble"))
                            .findFirst()
                            .orElseThrow()
                            .getName());
            assertTrue(catalog.algorithmTopics().toString().contains("Redis Bubble"));
            assertEquals(game.lessonRules(), game.lessonRules());
            assertEquals(game.curriculum().getLessons(), game.curriculum().getLessons());
        } finally {
            jdbc.update("update algorithms set name=? where id='bubble'", previous);
        }
    }

    @Test
    void cacheHitUsesTypedJsonAndExpiresWithJitter() {
        String view = "typed-" + UUID.randomUUID();
        var calls = new AtomicInteger();
        assertEquals(
                "cached",
                cache.value(
                        "settings",
                        view,
                        String.class,
                        () -> {
                            calls.incrementAndGet();
                            return "cached";
                        }));
        assertEquals(
                "cached",
                secondInstance()
                        .value(
                                "settings",
                                view,
                                String.class,
                                () -> {
                                    fail("Cache miss");
                                    return null;
                                }));
        assertEquals(1, calls.get());
        long rev =
                jdbc.queryForObject(
                        "select revision from shared_cache_versions where domain='settings'",
                        Long.class);
        String key = properties.key("shared") + ":settings:" + rev + ":" + view;
        Long ttl = redis.getExpire(key);
        assertNotNull(ttl);
        assertTrue(ttl >= 299 && ttl <= 330);
        redis.delete(key);
        assertEquals("reloaded", cache.value("settings", view, String.class, () -> "reloaded"));
    }

    @Test
    void distributedSingleFlightLoadsOnlyOnceForConcurrentColdMisses() throws Exception {
        String view = "flight-" + UUID.randomUUID();
        var loads = new AtomicInteger();
        var other = secondInstance();
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<String>>();
            for (int i = 0; i < 8; i++) {
                VersionedCache instance = i % 2 == 0 ? cache : other;
                futures.add(
                        pool.submit(
                                () -> {
                                    gate.await();
                                    return instance.value(
                                            "settings",
                                            view,
                                            String.class,
                                            () -> {
                                                loads.incrementAndGet();
                                                try {
                                                    Thread.sleep(80);
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                }
                                                return "one";
                                            });
                                }));
            }
            gate.countDown();
            for (var future : futures) assertEquals("one", future.get());
        }
        assertEquals(1, loads.get());
    }

    @Test
    void corruptJsonIsEvictedAndReloadedWithoutDisablingRedis() {
        String view = "corrupt-" + UUID.randomUUID();
        long rev =
                jdbc.queryForObject(
                        "select revision from shared_cache_versions where domain='settings'",
                        Long.class);
        String key = properties.key("shared") + ":settings:" + rev + ":" + view;
        redis.opsForValue().set(key, "{broken-json");
        assertEquals("repaired", cache.value("settings", view, String.class, () -> "repaired"));
        assertTrue(availability.available());
        assertEquals(
                "repaired",
                secondInstance()
                        .value(
                                "settings",
                                view,
                                String.class,
                                () -> {
                                    fail("Expected repaired value");
                                    return null;
                                }));
    }
}
