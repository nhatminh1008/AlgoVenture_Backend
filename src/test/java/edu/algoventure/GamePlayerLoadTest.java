package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.security.JwtTokenService;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Opt-in. Use an empty, disposable local PostgreSQL database with pg_stat_statements. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.hikari.maximum-pool-size=10",
    "app.redis.enabled=false", "app.ai.url="})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named="ALGOVENTURE_HTTP_LOAD_TEST", matches="true")
@EnabledIfEnvironmentVariable(named="TEST_DB_URL", matches="jdbc:postgresql://127\\.0\\.0\\.1:\\d+/av_(preflight|load)_test")
class GamePlayerLoadTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtTokenService tokens;
    @Autowired ObjectMapper json;
    @Autowired HikariDataSource pool;
    @Autowired ServerTimes serverTimes;

    static class ServerTimes {
        final Map<String, Queue<Integer>> times = new ConcurrentHashMap<>();
        final Set<Integer> guestPorts = ConcurrentHashMap.newKeySet();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Measurements {
        @Bean ServerTimes serverTimes() { return new ServerTimes(); }

        @Bean FilterRegistrationBean<Filter> loadTimes(ServerTimes data) {
            Filter timer = (request, response, chain) -> {
                String path = ((HttpServletRequest)request).getRequestURI();
                if ("/api/game/sync-status".equals(path)) {
                    // Every launch is a different device, even with a single load generator.
                    // Do not let the shared HTTP client reuse earlier guest TCP connections.
                    ((jakarta.servlet.http.HttpServletResponse)response).setHeader("Connection", "close");
                    data.guestPorts.add(request.getRemotePort());
                }
                if (path.startsWith("/api/game/me/learning-attempts/")) path = "/api/game/me/learning-attempts/:id";
                long start = System.nanoTime();
                try { chain.doFilter(request, response); }
                finally { record(data.times, path, start); }
            };
            var bean = new FilterRegistrationBean<>(timer);
            bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
            bean.addUrlPatterns("/api/game/me/state", "/api/game/me/search-challenges",
                    "/api/learner/game-notifications", "/api/game/me/completions",
                    "/api/game/me/learning-attempts/*", "/api/game/sync-status", "/api/game/me/sync-status");
            return bean;
        }
    }

    private static void record(Map<String, Queue<Integer>> target, String key, long start) {
        int ms = (int)((System.nanoTime() - start) / 1_000_000);
        target.computeIfAbsent(key, name -> new ConcurrentLinkedQueue<>()).add(ms);
    }
    private HttpClient http;
    private final int players = Integer.parseInt(System.getenv().getOrDefault("AV_TEST_PLAYERS", "2000"));
    private final int windowMs = players < 100 ? 1000 : 60000;
    private final int playWindowMs = players < 100 ? 1000 : 20000;
    private final boolean immediate = Boolean.parseBoolean(System.getenv("AV_TEST_IMMEDIATE_CHECKPOINT"));
    private final boolean firstLogin = Boolean.parseBoolean(System.getenv("AV_TEST_NEW_PROFILE"));
    private final boolean burstEntry = Boolean.parseBoolean(System.getenv("AV_TEST_BURST_ENTRY"));
    private final boolean finishBurst = Boolean.parseBoolean(System.getenv("AV_TEST_FINISH_BURST"));
    // Negative disables this extra wave. Zero models the old immediate guest startup.
    private final int guestSpreadMs = Integer.parseInt(System.getenv().getOrDefault("AV_TEST_GUEST_START_MS", "-1"));
    private volatile long releasedAt;
    private final CountDownLatch checkpoints = new CountDownLatch(players);
    private final CountDownLatch finalAcks = new CountDownLatch(players);
    private final CountDownLatch receipts = new CountDownLatch(players);
    private final AtomicInteger posting = new AtomicInteger(), postingPeak = new AtomicInteger();
    private final AtomicInteger finalConnectErrors = new AtomicInteger(), completionConnectErrors = new AtomicInteger();
    private final AtomicInteger confirmedStarts = new AtomicInteger();
    private final AtomicInteger connectionRetries = new AtomicInteger();
    private final String prefix = "load-" + UUID.randomUUID() + "-";
    private final Map<String, String> displayNames = new HashMap<>();
    private final Map<String, Object> results = new LinkedHashMap<>();
    private final Map<String, Queue<Integer>> timings = new ConcurrentHashMap<>();
    private final Map<String, Queue<Integer>> cohorts = new ConcurrentHashMap<>();
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    private final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
    private static final String STATUS = "/game/me/sync-status";
    private static final String CHALLENGE = "/game/me/search-challenges?lessonId=linear&difficulty=easy";

    @Test void simulatePlayers() throws Exception {
        assertTrue(players >= 1 && players <= 2000);
        assertTrue(Set.of("av_preflight_test", "av_load_test").contains(jdbc.queryForObject("select current_database()", String.class)));
        jdbc.execute("create extension if not exists pg_stat_statements");
        String users = firstLogin ? """
            INSERT INTO app_users(id,email,name,password_hash,role,status,auth_version,joined)
            SELECT gen_random_uuid()::text, ?||n||'@example.test', 'Player '||n,'not-used',2,0,0,now()
            FROM generate_series(1,?) n RETURNING id,email,name,name
            """ : """
            INSERT INTO app_users(id,email,name,password_hash,role,status,auth_version,joined,game_id,display_name,avatar)
            SELECT gen_random_uuid()::text, ?||n||'@example.test', 'Test '||n,'not-used',2,0,0,now(),
                   nextval('app_users_game_id_seq'),'Player '||n,'fox'
            FROM generate_series(1,?) n RETURNING id,email,name,display_name
            """;
        var sessions = jdbc.query(users, (rs, i) -> {
                var token = tokens.issueToken(AccountResponse.builder().id(rs.getString(1)).email(rs.getString(2))
                        .name(rs.getString(3)).role("learner").status("Active").authVersion(0L).build()).getToken();
                displayNames.put(token, rs.getString(4));
                return token;
            }, prefix, players);
        assertEquals(players, new HashSet<>(sessions).size());
        results.put("players", players);
        results.put("firstGameLogin", firstLogin);
        results.put("burstEntry", burstEntry);
        results.put("spreadMs", finishBurst ? 0 : windowMs);
        results.put("finishBurst", finishBurst);
        results.put("playWaveMs", playWindowMs);
        results.put("checkpointSchedule", immediate || players < 100 ? "immediate" : "15-30s");
        if (guestSpreadMs >= 0) measureGuestLaunch(sessions);
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(15)).build()) {
            http = client;
            for (int i=0; i<Math.min(50, players); i++) status("warm", sessions.get(i));
            phase("burst", sessions, 0, (token, i) -> {
                try {
                    status("burst", token);
                } catch (java.net.ConnectException | HttpConnectTimeoutException e) {
                    connectionRetries.incrementAndGet();
                    Thread.sleep(ThreadLocalRandom.current().nextLong(2000, 5001));
                    status("retryBurst", token);
                }
                record(timings, "signedInReady", releasedAt);
            });
            results.put("initialBurstConnectionErrors", connectionRetries.get());
            phase("resume", sessions, Math.min(4000, windowMs), (token, i) -> status("resume", token));
            if (!finishBurst) phase("idle", sessions, windowMs, (token, i) -> status("idle", token));
            phase("play", sessions, playWindowMs, this::play);
            results.put("peakCompletionPosts", postingPeak.get());
            results.put("finalInitialConnectionErrors", finalConnectErrors.get());
            results.put("completionInitialConnectionErrors", completionConnectErrors.get());
            results.put("simultaneousOpenAttempts", confirmedStarts.get());
            // Measure returning players separately. The original game wave has already finished.
            phase("returning", sessions, playWindowMs, (token, i) -> {
                var history = profile("returningState", token).path("history");
                if (history.size() != 1 || !"linear".equals(history.path(0).path("lesson").asText()))
                    throw new AssertionError("missing or duplicate history");
            });
            if (burstEntry) {
                // Additional stress test after gameplay. Release all clients together for each
                // endpoint. Never retry a POST after a response timeout or ambiguous IO failure.
                entryWave("stateBurst", sessions, (token, i) -> profile("stateBurst", token));
                entryWave("challengeBurst", sessions, (token, i) -> {
                    var deck = request("challengeBurst", token, CHALLENGE, "POST", null, 201);
                    if (deck.path("clientAttemptId").asText().isBlank() || deck.path("input").isEmpty())
                        throw new AssertionError("invalid deck");
                });
            }
        }
        var decks = jdbc.queryForObject("""
            SELECT count(*) FROM (
                SELECT u.id FROM app_users u JOIN game_challenges c ON c.user_id=u.id
                WHERE u.email LIKE ? AND c.lesson_id='linear'
                GROUP BY u.id HAVING count(*)=?
            ) verified
            """, Integer.class, prefix + "%", burstEntry ? 2 : 1);
        results.put("playersWithExpectedDeckCount", decks);
        var saved = jdbc.queryForMap("""
            SELECT count(*) AS attempts, count(distinct a.user_id) AS learners,
                   count(*) filter(where lower(a.status)='completed') AS completed,
                   count(*) filter(where r.receipt_recorded) AS receipts,
                   count(distinct r.practice_event_id) AS practice_events, count(s.client_attempt_id) AS stage_scores
            FROM learning_attempts a JOIN app_users u ON u.id=a.user_id
            LEFT JOIN accepted_attempts r USING(user_id,client_attempt_id)
            LEFT JOIN game_stage_scores s ON s.user_id=a.user_id AND s.client_attempt_id=a.client_attempt_id
            WHERE u.email LIKE ?
            """, prefix + "%");
        results.put("stored", saved);
        results.put("http", summarize(timings));
        results.put("server", summarize(serverTimes.times));
        results.put("byArrival", summarize(cohorts));
        results.put("failures", failures);
        json.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/game-load.json").toFile(), results);
        assertTrue(failures.isEmpty(), failures.toString());
        assertEquals(players, decks);
        assertEquals(players, confirmedStarts.get());
        saved.forEach((key, count) -> assertEquals(players, ((Number)count).intValue(), key));
    }

    // First HTTP requests against this JVM. Include scheduling, startup delay and retry
    // backoff in guestReady. The authenticated stress wave still has zero startup delay.
    private void measureGuestLaunch(List<String> sessions) throws Exception {
        assertTrue(guestSpreadMs <= 10000);
        results.put("guestSpreadMs", guestSpreadMs);
        var retries = new AtomicInteger();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(15)).build()) {
            http = client;
            phase("guestLaunch", sessions, 0, (ignored, i) -> {
                if (guestSpreadMs > 0) Thread.sleep(ThreadLocalRandom.current().nextInt(guestSpreadMs + 1));
                try {
                    guestStatus("guestConnect");
                } catch (java.net.ConnectException | HttpConnectTimeoutException e) {
                    retries.incrementAndGet();
                    Thread.sleep(ThreadLocalRandom.current().nextLong(2000, 5001));
                    guestStatus("retryGuestConnect");
                }
                record(timings, "guestReady", releasedAt);
            });
        }
        results.put("guestInitialConnectionErrors", retries.get());
        results.put("distinctGuestPorts", serverTimes.guestPorts.size());
    }

    private static Map<String, Object> summarize(Map<String, Queue<Integer>> timings) {
        var stats = new TreeMap<String, Object>();
        timings.forEach((label, times) -> {
            var sorted = times.stream().sorted().toList();
            int n = sorted.size();
            stats.put(label, Map.of("requests", n, "p50Ms", sorted.get((n-1)/2),
                    "p95Ms", sorted.get((int)Math.ceil(n*.95)-1), "p99Ms", sorted.get((int)Math.ceil(n*.99)-1),
                    "maxMs", sorted.getLast()));
        });
        return stats;
    }

    interface Scenario { void run(String token, int index) throws Exception; }

    private void entryWave(String name, List<String> sessions, Scenario scenario) throws Exception {
        var retries = new AtomicInteger();
        phase(name, sessions, 0, (token, i) -> {
            try {
                scenario.run(token, i);
            } catch (java.net.ConnectException | HttpConnectTimeoutException e) {
                retries.incrementAndGet();
                Thread.sleep(ThreadLocalRandom.current().nextLong(2000, 5001));
                scenario.run(token, i);
            }
        });
        results.put(name + "InitialConnectionErrors", retries.get());
    }

    private long statements() {
        return jdbc.queryForObject("""
            SELECT coalesce(sum(calls),0) FROM pg_stat_statements WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database())
            AND query NOT ILIKE '%pg_stat_statements%' AND trim(query) ~* '^(select|with|insert|update|delete)\\y'
            """, Long.class);
    }

    private void phase(String name, List<String> sessions, int spread, Scenario scenario) throws Exception {
        var ready = new CountDownLatch(players);
        var go = new CountDownLatch(1);
        peak.set(0);
        var waiting = new AtomicInteger();
        var connections = pool.getHikariPoolMXBean();
        long start, before;
        try (var sampler = Executors.newSingleThreadScheduledExecutor();
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < players; i++) {
                int index = i;
                executor.execute(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        Thread.sleep((long)spread * index / players);
                        scenario.run(sessions.get(index), index);
                    } catch (Exception | AssertionError e) {
                        String reason = e instanceof AssertionError ? e.getMessage() : e.getClass().getSimpleName();
                        failures.merge(name + "/" + reason, 1, Integer::sum);
                    }
                });
            }
            ready.await();
            before = statements();
            sampler.scheduleAtFixedRate(() -> waiting.accumulateAndGet(connections.getThreadsAwaitingConnection(), Math::max),
                    0, 25, TimeUnit.MILLISECONDS);
            start = System.nanoTime();
            releasedAt = start;
            go.countDown();
        }
        var result = Map.of("elapsedMs", (System.nanoTime()-start)/1_000_000, "peakClientRequests", peak.get(),
                "sqlCalls", statements() - before, "peakWaitingForDatabase", waiting.get());
        results.put(name, result);
        System.out.println("Load phase " + name + " " + result + " failures=" + failures);
    }

    private JsonNode request(String label, String token, String path, String method, Object data, int expected) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
            .timeout(Duration.ofSeconds(45));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        var req = builder
            .header("Content-Type", "application/json").method(method, data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(data))).build();
        long start = System.nanoTime();
        HttpResponse<byte[]> response;
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        try {
            response = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        } finally {
            active.decrementAndGet();
            record(timings, label, start);
        }
        if (response.statusCode() != expected) {
            if (players < 100) System.out.println(label + " " + json.readTree(response.body()).path("message").asText());
            throw new AssertionError(label + " HTTP " + response.statusCode());
        }
        return json.readTree(response.body());
    }

    private void status(String label, String token) throws Exception {
        if (request(label, token, STATUS, "GET", null, 200).path("progressVersion").asLong() == 0)
            throw new AssertionError("missing personal revision");
    }

    private void guestStatus(String label) throws Exception {
        var status = request(label, null, "/game/sync-status", "GET", null, 200);
        if (!status.has("maintenance") || status.path("progressVersion").asLong(-1) != 0)
            throw new AssertionError("invalid guest status");
    }

    private JsonNode profile(String label, String token) throws Exception {
        var state = request(label, token, "/game/me/state", "GET", null, 200);
        var profile = state.path("profile");
        if (!displayNames.get(token).equals(profile.path("name").asText()) || state.path("lessonRules").isEmpty())
            throw new AssertionError("wrong profile or missing catalog");
        return profile;
    }

    private void play(String token, int index) throws Exception {
        String cohort = index < players / 10 ? "first10pct" : "remaining90pct";
        long start = System.nanoTime();
        if (!profile("state", token).path("history").isEmpty()) throw new AssertionError("unexpected initial history");
        record(cohorts, cohort + "/state", start);
        request("notifications", token, "/learner/game-notifications", "GET", null, 200);
        start = System.nanoTime();
        var issue = request("challenge", token, CHALLENGE, "POST", null, 201);
        record(cohorts, cohort + "/challenge", start);
        var id = issue.path("clientAttemptId").asText();
        String path = "/game/me/learning-attempts/" + id + "?format=gameplay-v1";
        var actions = new ArrayList<Map<String, Object>>();
        var events = new ArrayList<Map<String, Object>>();
        events.add(event(1, "started"));
        var log = new LinkedHashMap<String,Object>(Map.of("schemaVersion",1, "engineVersion","gameplay-v1",
            "lessonId","linear","mode","play","source","map","difficulty","easy","stage",1,
            "startedAt", Instant.now().toString(),"events",events));
        log.put("inputSnapshot", Map.of("values",issue.path("input"),"target",issue.path("target")));
        log.put("serverChallengeId", id);
        for (int i=0; i<issue.path("input").size(); i++) {
            actions.add(Map.of("action","scan","index",i));
            if (issue.path("input").get(i).equals(issue.path("target"))) {
                actions.add(Map.of("action","claim","index",i));
                break;
            }
        }
        for (var action : actions) {
            var e = event(events.size()+1,"action");
            e.putAll(action);
            e.put("clientOutcome","accepted");
            events.add(e);
            if (events.size() == 2) {
                // The normal client persists locally, then sends the first dirty batch after 15-30 s.
                // The optional stress profile sends it immediately with the initial read wave.
                if (!immediate && players >= 100)
                    Thread.sleep(15000 + Integer.toUnsignedLong(UUID.fromString(id).hashCode()) % 15001);
                upload("checkpoint", token, path, log, events.size());
                // Every player must have an acknowledged in-progress attempt before any player finishes.
                confirmedStarts.incrementAndGet();
                checkpoints.countDown();
                if (!checkpoints.await(90, TimeUnit.SECONDS)) throw new AssertionError("missing checkpoint");
                if (!finishBurst) Thread.sleep(100L + (long) playWindowMs * index / players);
            }
        }
        var finish = event(events.size()+1,"completed");
        finish.put("details",Map.of("activePlayMs", 0));
        finish.put("clientTimeScore",1000);
        events.add(finish);
        long finishing = System.nanoTime();
        try {
            upload("final", token, path, log, events.size());
        } catch (java.net.ConnectException | HttpConnectTimeoutException e) {
            if (!finishBurst) throw e;
            finalConnectErrors.incrementAndGet();
            Thread.sleep(ThreadLocalRandom.current().nextLong(2000, 5001));
            upload("reconnectFinal", token, path, log, events.size());
        }
        if (finishBurst) record(timings, "logConfirmed", finishing);
        record(cohorts, cohort + "/final", finishing);
        if (finishBurst) {
            // Release all POSTs together only after all terminal logs are acknowledged.
            finalAcks.countDown();
            if (!finalAcks.await(90, TimeUnit.SECONDS)) throw new AssertionError("missing final ACK");
        }
        var body = Map.of("clientAttemptId",id, "lessonId","linear","stage",1,"actions",actions);
        start = System.nanoTime();
        JsonNode saved;
        postingPeak.accumulateAndGet(posting.incrementAndGet(), Math::max);
        try {
            saved = request("completion", token, "/game/me/completions", "POST", body, 200);
        } catch (java.net.ConnectException | HttpConnectTimeoutException e) {
            // Retry only when the connection never opened. Never replay an ambiguous
            // in-flight POST here. Keep this separate from the deliberate replay group.
            if (!finishBurst) throw e;
            completionConnectErrors.incrementAndGet();
            Thread.sleep(ThreadLocalRandom.current().nextLong(2000, 5001));
            saved = request("reconnectCompletion", token, "/game/me/completions", "POST", body, 200);
        } finally {
            posting.decrementAndGet();
        }
        if (finishBurst) record(timings, "submissionConfirmed", start);
        record(cohorts, cohort + "/completion", start);
        record(timings, "finishToReceipt", finishing);
        if (!id.equals(saved.path("attemptScore").path("clientAttemptId").asText()))
            throw new AssertionError("missing receipt");
        if (finishBurst) {
            receipts.countDown();
            if (!receipts.await(90, TimeUnit.SECONDS)) throw new AssertionError("missing receipt in wave");
        }
        if (index % 10 == 0) {
            upload("retryFinal", token, path, log, events.size());
            var retry = request("retryCompletion", token, "/game/me/completions","POST",body,200);
            if (!saved.path("attemptScore").equals(retry.path("attemptScore")))
                throw new AssertionError("changed replay score");
        }
    }

    private void upload(String label, String token, String path, Object log, int count) throws Exception {
        var ack = request(label,token,path,"PUT",log,200);
        if (ack.path("acknowledgedSequence").asInt() != count) throw new AssertionError("missing events " + label);
        if (!label.equals("checkpoint") && ack.path("clientTimeScore").asInt() != 1000)
            throw new AssertionError("missing score acknowledgement " + label);
    }

    private Map<String,Object> event(int sequence, String kind) {
        return new LinkedHashMap<>(Map.of("eventId",UUID.randomUUID(),"sequence",sequence,"kind",kind,
            "elapsedMs",sequence*100,"occurredAt",Instant.now().toString()));
    }
}
