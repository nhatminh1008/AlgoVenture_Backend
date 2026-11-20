package edu.algoventure.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;

import edu.algoventure.exception.ApplicationException;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.IntStream;

@Component
@RequiredArgsConstructor
public class VersionedCache {
    private final StringRedisTemplate redis;
    private final RedisAvailability availability;
    private final RedisCacheProperties properties;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;
    private final ReentrantLock[] stripes =
            IntStream.range(0, 32).mapToObj(i -> new ReentrantLock()).toArray(ReentrantLock[]::new);
    private final Map<String, LocalValue> local = new ConcurrentHashMap<>();

    private record LocalValue(Object value, long until) {}

    private static final DefaultRedisScript<Long> UNLOCK =
            new DefaultRedisScript<>(
                    """
                    if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) end
                    return 0
                    """,
                    Long.class);

    public boolean usable() {
        return properties.isEnabled()
                && !(TransactionSynchronizationManager.isActualTransactionActive()
                        && !TransactionSynchronizationManager.isCurrentTransactionReadOnly());
    }

    public <T> T value(String domain, String view, Class<T> type, Supplier<T> load) {
        return get(domain, view, json.constructType(type), load);
    }

    public <T> List<T> list(String domain, String view, Class<T> item, Supplier<List<T>> load) {
        return get(
                domain,
                view,
                json.getTypeFactory().constructCollectionType(List.class, item),
                load);
    }

    public <T> Map<String, T> map(
            String domain, String view, Class<T> item, Supplier<Map<String, T>> load) {
        return get(
                domain,
                view,
                json.getTypeFactory().constructMapType(Map.class, String.class, item),
                load);
    }

    private <T> T get(String domain, String view, JavaType type, Supplier<T> load) {
        // Never cache an uncommitted mutation, including a read method joining a write transaction.
        if (!usable()) return load.get();
        meters.counter("algoventure.cache.version.reads").increment();
        long revision =
                jdbc.queryForObject(
                        "SELECT revision FROM shared_cache_versions WHERE domain=?",
                        Long.class,
                        domain);
        String key = properties.key("shared") + ":" + domain + ":" + revision + ":" + view;
        T hit = read(key, type);
        if (hit != null) {
            count(domain, "hit");
            return hit;
        }
        count(domain, "miss");
        ReentrantLock lock = stripes[(key.hashCode() & Integer.MAX_VALUE) % stripes.length];
        boolean held = false;
        try {
            held = lock.tryLock(300, TimeUnit.MILLISECONDS);
            if (!held) throw busy();
            hit = read(key, type);
            if (hit != null) return hit;
            if (!availability.available()) return local(key, load);
            String token = UUID.randomUUID().toString();
            boolean owner = false;
            try {
                try {
                    owner =
                            Boolean.TRUE.equals(
                                    redis.opsForValue()
                                            .setIfAbsent(
                                                    key + ":load", token, Duration.ofSeconds(10)));
                } catch (DataAccessException error) {
                    availability.failure();
                    return local(key, load);
                }
                if (!owner) {
                    for (int attempt = 0; attempt < 10; attempt++) {
                        TimeUnit.MILLISECONDS.sleep(20);
                        hit = read(key, type);
                        if (hit != null) return hit;
                        if (!availability.available()) return local(key, load);
                    }
                    throw busy();
                }
                long started = System.nanoTime();
                T result = load.get();
                meters.timer("algoventure.cache.load", "domain", domain)
                        .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
                try {
                    long jitter = ThreadLocalRandom.current().nextLong(1, 31);
                    redis.opsForValue()
                            .set(
                                    key,
                                    json.writeValueAsString(result),
                                    properties.getSharedTtl().plusSeconds(jitter));
                    availability.success();
                } catch (Exception error) {
                    availability.failure();
                }
                remember(key, result);
                return result;
            } finally {
                if (owner) {
                    try {
                        redis.execute(UNLOCK, List.of(key + ":load"), token);
                    } catch (RuntimeException error) {
                        availability.failure();
                    }
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw busy();
        } finally {
            if (held) lock.unlock();
        }
    }

    private <T> T read(String key, JavaType type) {
        if (!availability.available()) return null;
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null) return null;
            try {
                T result = json.readValue(raw, type);
                availability.success();
                return result;
            } catch (JsonProcessingException invalid) {
                meters.counter("algoventure.cache.schema.errors").increment();
                redis.delete(key);
                return null;
            }
        } catch (Exception error) {
            availability.failure();
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T local(String key, Supplier<T> load) {
        var hit = local.get(key);
        if (hit != null && hit.until() > System.nanoTime()) return (T) hit.value();
        T result = load.get();
        remember(key, result);
        return result;
    }

    private void remember(String key, Object result) {
        if (local.size() >= 64) local.clear();
        local.put(
                key,
                new LocalValue(result, System.nanoTime() + properties.getFallbackTtl().toNanos()));
    }

    private void count(String domain, String result) {
        meters.counter("algoventure.cache.requests", "domain", domain, "result", result)
                .increment();
    }

    private ApplicationException busy() {
        return ApplicationException.serviceUnavailable(
                "Dữ liệu đang được làm mới. Vui lòng thử lại.");
    }
}
