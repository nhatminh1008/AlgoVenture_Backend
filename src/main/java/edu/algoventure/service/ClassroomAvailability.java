package edu.algoventure.service;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A gap is a platform outage only when no API instance could report to the shared DB.
 * An offline learner never writes this clock. The normal pause union handles overlap. */
@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name="app.classroom.monitor-enabled", havingValue="true", matchIfMissing=true)
@RequiredArgsConstructor
@Slf4j
public class ClassroomAvailability implements SmartInitializingSingleton {
    private final JdbcTemplate jdbc;
    private final java.util.concurrent.ScheduledExecutorService monitor =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("classroom-availability").factory());

    @Override public void afterSingletonsInstantiated() {
        // Recover the gap before scheduled quiz expiry starts. Do not share its worker,
        // as grading a busy class can legitimately take several seconds.
        tick();
        monitor.scheduleWithFixedDelay(() -> {
            try { tick(); }
            catch (RuntimeException error) { log.warn("Could not update classroom availability",error); }
        },1,1,TimeUnit.SECONDS);
    }

    @PreDestroy void stop() { monitor.shutdownNow(); }

    void tick() {
        jdbc.update("""
                WITH prior AS MATERIALIZED (
                    SELECT last_seen FROM classroom_availability WHERE singleton FOR UPDATE
                ), pulse AS (
                    INSERT INTO classroom_availability(singleton,last_seen)
                    SELECT true,clock_timestamp() FROM (SELECT count(*) FROM prior) p
                    ON CONFLICT(singleton) DO UPDATE SET last_seen=clock_timestamp()
                    RETURNING last_seen
                )
                INSERT INTO classroom_pauses(scope,started_at,ended_at)
                SELECT 'platform',prior.last_seen,pulse.last_seen FROM prior CROSS JOIN pulse
                WHERE pulse.last_seen-prior.last_seen >= interval '3 seconds'
                """);
    }
}
