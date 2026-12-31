package edu.algoventure.service;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassroomAvailabilityIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired GameDatabaseClock clock;
    @Autowired ClassroomLifecycle lifecycle;

    @Test void aMissingHeartbeatIsRecordedOnceEvenAcrossNodesAndOverlappingMaintenance() {
        var monitor = new ClassroomAvailability(db);
        var second = new ClassroomAvailability(db);
        try {
            db.update("delete from classroom_availability");
            db.update("delete from classroom_pauses where scope='platform'");
            monitor.tick();
            var start=clock.now().minusSeconds(50);
            db.update("update classroom_availability set last_seen=clock_timestamp()-interval '24 seconds'");
            db.update("""
                    insert into classroom_pauses(scope,started_at,ended_at)
                    select 'class:check',last_seen-interval '10 seconds',last_seen+interval '10 seconds'
                    from classroom_availability
                    """);
            monitor.tick();
            second.tick();
            assertEquals(1,db.queryForObject("select count(*) from classroom_pauses where scope='platform'",Integer.class));
            var now=clock.now();
            assertEquals(24,lifecycle.pausedTime("other","bubble",start,now,null).getSeconds(),1);
            assertEquals(34,lifecycle.pausedTime("check","bubble",start,now,null).getSeconds(),1);
            assertTrue(lifecycle.pausedTime("check","bubble",now,clock.now(),null).isZero());
            assertTrue(lifecycle.pausedTime("check",null,start,now,start.plusSeconds(5)).isZero());
            db.update("insert into classroom_pauses(scope,started_at,ended_at) values ('lesson:subsecond',?,?)",
                java.sql.Timestamp.from(start),java.sql.Timestamp.from(start.plusMillis(775)));
            assertEquals(775,lifecycle.pausedTime("other","subsecond",start,start.plusSeconds(1),null).toMillis());
        } finally {
            monitor.stop();
            second.stop();
        }
    }
}
