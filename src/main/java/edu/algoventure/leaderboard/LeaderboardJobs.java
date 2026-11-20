package edu.algoventure.leaderboard;

import edu.algoventure.cache.RedisCacheProperties;

import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "app.redis.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class LeaderboardJobs {
    private final LeaderboardProjection projection;
    private final RedisCacheProperties properties;

    public LeaderboardJobs(
            LeaderboardProjection projection,
            RedisCacheProperties properties,
            MeterRegistry meters) {
        this.projection = projection;
        this.properties = properties;
        meters.gauge(
                "algoventure.leaderboard.outbox.pending",
                projection,
                p -> properties.isEnabled() ? p.pending() : 0);
        meters.gauge(
                "algoventure.leaderboard.sync.lag.seconds",
                projection,
                p -> properties.isEnabled() ? p.lagSeconds() : 0);
    }

    @Scheduled(
            fixedDelayString = "${app.redis.sync-delay:1000}",
            initialDelayString = "${app.redis.sync-delay:1000}")
    public void sync() {
        if (properties.isEnabled()) projection.drain();
    }

    @Scheduled(
            fixedDelayString = "${app.redis.reconcile-delay:600000}",
            initialDelayString = "${app.redis.reconcile-delay:600000}")
    public void reconcile() {
        if (properties.isEnabled()) projection.reconcile();
    }
}
