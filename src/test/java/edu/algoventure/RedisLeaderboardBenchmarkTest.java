package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import edu.algoventure.cache.RedisCacheProperties;
import edu.algoventure.leaderboard.LeaderboardPeriod;
import edu.algoventure.leaderboard.LeaderboardSource;

import io.micrometer.core.instrument.MeterRegistry;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

// The benchmark reconciles explicitly. A cached scheduler can otherwise take the projection lock
// while the next Redis integration test is running.
@SpringBootTest(properties = {"spring.jpa.properties.hibernate.generate_statistics=true", "app.redis.scheduling-enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "ALGOVENTURE_BENCHMARK", matches = "true")
class RedisLeaderboardBenchmarkTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired EntityManagerFactory emf;
    @Autowired ApplicationContext context;
    @Autowired MeterRegistry meters;

    @Test
    void benchmarkRealLeaderboardApiOnSyntheticData() throws Exception {
        String password = "Benchmark@Test123";
        boolean leaderboardEnabled =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "select enabled from feature_toggles where id='leaderboard'",
                                Boolean.class));
        jdbc.update("update feature_toggles set enabled=true where id='leaderboard'");
        jdbc.update(
                """
INSERT INTO app_users(id,email,name,password_hash,role,status,auth_version,joined,game_id,display_name,avatar)
SELECT 'redis-bench-'||lpad(n::text,5,'0'), 'redis-bench-'||n||'@example.test',
  'Benchmark '||n, ?,2,0,0,now(),nextval('app_users_game_id_seq'),'Player '||n,'fox'
FROM generate_series(1,1000) n
""",
                passwords.encode(password));
        jdbc.update(
                """
INSERT INTO completion_records(id,user_id,lesson_id,stage,completed_at,award_recorded,progress_recorded)
SELECT md5(u.id||a.id)::uuid::text,u.id,a.id,1,now(),true,false
  FROM app_users u CROSS JOIN algorithms a
 WHERE u.id LIKE 'redis-bench-%' AND a.id IN ('linear','binary','bubble','selection','insertion','merge','quick')
   AND abs(hashtext(u.id||a.id)::bigint)%3<>0
""");
        jdbc.update(
                """
INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status)
SELECT user_id,id,lesson_id,'{}',completed_at,'completed' FROM completion_records
WHERE user_id LIKE 'redis-bench-%'
""");
        jdbc.update(
                """
INSERT INTO game_stage_scores(user_id,client_attempt_id,lesson_id,stage,time_score,stars,
valid_moves,verified_errors,terminal,ranked,earned_at)
SELECT user_id,id,lesson_id,stage,points,CASE WHEN points>=800 THEN 3 WHEN points>=500 THEN 2 ELSE 1 END,
1,0,true,true,completed_at
FROM (SELECT *,100+(abs(hashtext(id)::bigint)%901)::int AS points FROM completion_records
WHERE user_id LIKE 'redis-bench-%') fixture
""");
        jdbc.execute("ANALYZE learning_attempts");
        jdbc.execute("ANALYZE game_stage_scores");
        // Bulk fixture creation bypasses autovacuum timing: use representative statistics in both
        // arms.
        jdbc.execute("ANALYZE app_users");
        jdbc.execute("ANALYZE completion_records");
        try {
            if (context.containsBean("leaderboardProjection"))
                context.getBean("leaderboardProjection")
                        .getClass()
                        .getMethod("reconcile")
                        .invoke(context.getBean("leaderboardProjection"));
            var login =
                    mvc.perform(
                                    post("/api/game/auth/login")
                                            .contentType("application/json")
                                            .content(
                                                    json.writeValueAsString(
                                                            Map.of(
                                                                    "email",
                                                                    "redis-bench-1@example.test",
                                                                    "password",
                                                                    password))))
                            .andExpect(status().isOk())
                            .andReturn();
            String token =
                    "Bearer "
                            + json.readTree(login.getResponse().getContentAsString())
                                    .path("token")
                                    .asText();
            for (int i = 0; i < 10; i++) request(token);
            var statistics = emf.unwrap(SessionFactory.class).getStatistics();
            statistics.clear();
            var times = Collections.synchronizedList(new ArrayList<Double>());
            double beforeJdbc = jdbcCount();
            double beforeHits = cacheRequests("hit");
            double beforeMisses = cacheRequests("miss");
            long start = System.nanoTime();
            try (var pool = Executors.newFixedThreadPool(16)) {
                var tasks = new ArrayList<Callable<Void>>();
                for (int i = 0; i < 160; i++)
                    tasks.add(
                            () -> {
                                long t = System.nanoTime();
                                request(token);
                                times.add((System.nanoTime() - t) / 1e6);
                                return null;
                            });
                for (var future : pool.invokeAll(tasks)) future.get();
            }
            double elapsed = (System.nanoTime() - start) / 1e9;
            Collections.sort(times);
            var result = new LinkedHashMap<String, Object>();
            result.put(
                    "phase",
                    System.getenv().getOrDefault("ALGOVENTURE_BENCHMARK_PHASE", "baseline"));
            result.put("players", 1000);
            result.put("rankingModel", "verified-stage-bests-v1");
            result.put("requests", times.size());
            result.put("threads", 16);
            result.put(
                    "averageMs",
                    times.stream().mapToDouble(Double::doubleValue).average().orElseThrow());
            result.put("p50Ms", times.get(79));
            result.put("p95Ms", times.get(151));
            result.put("p99Ms", times.get(158));
            result.put("requestsPerSecond", times.size() / elapsed);
            result.put("hibernatePreparedStatements", statistics.getPrepareStatementCount());
            result.put("instrumentedJdbcQueries", jdbcCount() - beforeJdbc);
            result.put(
                    "totalMeasuredDbStatements",
                    statistics.getPrepareStatementCount() + jdbcCount() - beforeJdbc);
            double hits = cacheRequests("hit") - beforeHits;
            double misses = cacheRequests("miss") - beforeMisses;
            result.put("leaderboardCacheHits", hits);
            result.put("leaderboardCacheMisses", misses);
            result.put(
                    "leaderboardCacheHitRate", hits + misses == 0 ? null : hits / (hits + misses));
            result.put(
                    "heapUsedBytes",
                    Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            result.put(
                    "completionRows",
                    jdbc.queryForObject(
                            "select count(*) from completion_records where user_id like"
                                    + " 'redis-bench-%'",
                            Long.class));
            result.put(
                    "explain",
                    jdbc.queryForList(
                            """
EXPLAIN (ANALYZE,BUFFERS,FORMAT TEXT)
SELECT user_id,lesson_id,stage,max(time_score) FROM game_stage_scores
WHERE ranked GROUP BY user_id,lesson_id,stage
""",
                            String.class));
            // With Redis off the API reads the ranked page directly. With Redis on
            // the full query is used only when rebuilding the projection.
            boolean rebuild = context.getBean(RedisCacheProperties.class).isEnabled();
            var queryField = LeaderboardSource.class.getDeclaredField(rebuild ? "QUERY" : "STANDINGS");
            queryField.setAccessible(true);
            String query = (String) queryField.get(null);
            Object[] parameters = rebuild
                    ? new Object[] {Timestamp.from(LeaderboardPeriod.start(Instant.now()))}
                    : new Object[] {Timestamp.from(Instant.EPOCH), 100, "redis-bench-00001"};
            if (rebuild) query = query.formatted("", "");
            result.put("sourceOperation", rebuild ? "projection-rebuild" : "standings");
            result.put(
                    "sourceExplain",
                    jdbc.queryForList(
                            "EXPLAIN (ANALYZE,BUFFERS,FORMAT TEXT) " + query,
                            String.class,
                            parameters));
            Path out = Path.of("target", "redis-benchmark-" + result.get("phase") + ".json");
            Files.writeString(
                    out, json.writerWithDefaultPrettyPrinter().writeValueAsString(result));
            System.out.println("REDIS_BENCHMARK " + json.writeValueAsString(result));
        } finally {
            jdbc.update("delete from completion_records where user_id like 'redis-bench-%'");
            jdbc.update("delete from learning_attempts where user_id like 'redis-bench-%'");
            jdbc.update("delete from app_users where id like 'redis-bench-%'");
            jdbc.update("delete from leaderboard_outbox where user_id like 'redis-bench-%'");
            if (context.containsBean("leaderboardProjection"))
                context.getBean("leaderboardProjection")
                        .getClass()
                        .getMethod("reconcile")
                        .invoke(context.getBean("leaderboardProjection"));
            jdbc.update(
                    "update feature_toggles set enabled=? where id='leaderboard'",
                    leaderboardEnabled);
        }
    }

    private double cacheRequests(String result) {
        return meters
                .find("algoventure.cache.requests")
                .tags("domain", "leaderboard", "result", result)
                .counters()
                .stream()
                .mapToDouble(c -> c.count())
                .sum();
    }

    private double jdbcCount() {
        return Stream.of(
                        "algoventure.cache.version.reads",
                        "algoventure.leaderboard.source.queries",
                        "algoventure.leaderboard.dirty.reads")
                .flatMap(name -> meters.find(name).counters().stream())
                .mapToDouble(c -> c.count())
                .sum();
    }

    private void request(String token) throws Exception {
        mvc.perform(
                        get("/api/game/leaderboard")
                                .param("period", "all-time")
                                .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries.length()").value(100))
                .andExpect(jsonPath("$.player.id").value("redis-bench-00001"));
    }
}
