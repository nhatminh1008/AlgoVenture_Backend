package edu.algoventure.cache;

import jakarta.annotation.PostConstruct;

import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties("app.redis")
@Getter
@Setter
public class RedisCacheProperties {
    private boolean enabled;
    private String namespace = "algoventure:local";
    private Duration fallbackTtl = Duration.ofSeconds(2);
    private Duration sharedTtl = Duration.ofMinutes(5);
    private Duration retention = Duration.ofDays(8);

    @PostConstruct
    public void validate() {
        if (enabled) key("leaderboard");
        if (fallbackTtl == null
                || fallbackTtl.isNegative()
                || fallbackTtl.isZero()
                || sharedTtl == null
                || sharedTtl.isNegative()
                || sharedTtl.isZero()
                || retention == null
                || retention.isNegative()
                || retention.isZero())
            throw new IllegalStateException("Redis cache durations must be positive");
    }

    public String key(String group) {
        if (!namespace.matches("[a-zA-Z0-9:_-]{1,100}"))
            throw new IllegalStateException(
                    "Redis namespace must identify the environment without braces or secrets");
        return namespace + ":v1:{" + group + "}";
    }
}
