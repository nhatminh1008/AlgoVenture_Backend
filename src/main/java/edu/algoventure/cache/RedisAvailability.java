package edu.algoventure.cache;

import io.micrometer.core.instrument.MeterRegistry;

import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
@RequiredArgsConstructor
public class RedisAvailability {
    private static final Logger log = LoggerFactory.getLogger(RedisAvailability.class);
    private final RedisCacheProperties properties;
    private final MeterRegistry meters;
    private final AtomicLong retryAt = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();

    public boolean available() {
        return properties.isEnabled() && System.nanoTime() >= retryAt.get();
    }

    public void success() {
        failures.set(0);
        retryAt.set(0);
    }

    public void failure() {
        long attempts = failures.incrementAndGet();
        long delay = Math.min(30, 1L << Math.min(5, attempts - 1));
        retryAt.set(System.nanoTime() + delay * 1_000_000_000L);
        meters.counter("algoventure.cache.errors").increment();
        if (attempts == 1 || attempts % 10 == 0)
            log.warn(
                    "Redis cache unavailable; PostgreSQL remains authoritative; retry in {}s",
                    delay);
    }
}
