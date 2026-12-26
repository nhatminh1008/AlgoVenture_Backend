package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.service.GameSyncService;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GameSyncServiceTest {
    private static GameSyncService.Status snapshot(boolean maintenance) {
        return new GameSyncService.Status(Instant.now(), maintenance, 1, 1, 1, 1, 0, 0, 0);
    }

    @Test void guestReadStartedAfterMaintenanceChangeCannotJoinAnAlreadyRunningQuery() throws Exception {
        var reading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var second = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var service = new GameSyncService(null) {
            @Override public Status status(String user) {
                assertNull(user);
                if (calls.incrementAndGet() != 1) return snapshot(true);
                reading.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
                return snapshot(false);
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(service::publicStatus);
            assertTrue(reading.await(5, TimeUnit.SECONDS));
            var later = pool.submit(() -> {
                second.countDown();
                return service.publicStatus();
            });
            try {
                assertTrue(second.await(5, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertFalse(first.get(5, TimeUnit.SECONDS).maintenance());
            assertTrue(later.get(5, TimeUnit.SECONDS).maintenance());
            assertEquals(2, calls.get());
        }
    }

    @Test void guestReadCanRecoverAfterFailureAndNeverReusesAnOldResult() {
        var calls = new AtomicInteger();
        var service = new GameSyncService(null) {
            @Override public Status status(String user) {
                return switch (calls.incrementAndGet()) {
                    case 1 -> throw new IllegalStateException("read failed");
                    case 2 -> snapshot(true);
                    default -> snapshot(false);
                };
            }
        };
        assertThrows(IllegalStateException.class, service::publicStatus);
        assertTrue(service.publicStatus().maintenance());
        assertFalse(service.publicStatus().maintenance());
        assertEquals(3, calls.get());
    }
}
