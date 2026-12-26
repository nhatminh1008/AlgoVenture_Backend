package edu.algoventure.service;

import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ResourceNotFoundException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Read only invalidation hints. Neither the presence nor value of a hint grants access. */
@Service
@RequiredArgsConstructor
public class GameSyncService {
    private final JdbcClient jdbc;
    private final ReentrantLock publicRead = new ReentrantLock();
    private final AtomicReference<CompletableFuture<Status>> waiting = new AtomicReference<>();

    public record Status(Instant serverTime, boolean maintenance, long settingsVersion,
                         long featuresVersion, long lessonRulesVersion, long achievementsVersion,
                         long progressVersion, long notificationsVersion, long classroomsVersion) {}

    // Used only by the security filter. Only Status can be returned over HTTP.
    public record GameIdentity(String id, UserRole role, UserStatus status, long authVersion,
                               Boolean maintenance, Status versions) {}
    public static final String REQUEST_STATUS = "edu.algoventure.gameSyncStatus";

    private static final String IDENTITY = """
            select u.id, u.role, u.status, u.auth_version, s.maintenance
              from app_users u left join system_settings s on s.id=1
             where u.email=:email
            """;

    // One PostgreSQL statement gives a consistent snapshot even while a teacher publishes work.
    // Never cache maintenance or depend on Redis for revocation or invalidation.
    private static final String GLOBAL = """
            select statement_timestamp() as server_time, settings.maintenance,
                   (select revision from shared_cache_versions where domain='settings') as settings_version,
                   (select revision from shared_cache_versions where domain='features') as features_version,
                   (select revision from shared_cache_versions where domain='algorithms') as lesson_rules_version,
                   (select revision from shared_cache_versions where domain='achievements') as achievements_version
              from system_settings settings where settings.id=1
            """;

    private static final String PERSONAL = """
            select u.id, u.role, u.status, u.auth_version, g.*,
                   coalesce(p.progress,1) as progress, coalesce(p.notifications,1) as notifications,
                   coalesce(p.classrooms,1) as classrooms,
                   (select coalesce(sum(v.revision),0) from game_class_versions v
                    join (select class_id from enrollments where user_id=u.id
                          union all select id from classrooms where instructor_id=u.id) rooms
                      on rooms.class_id=v.class_id) as room_changes
              from app_users u cross join (
            """ + GLOBAL + """
              ) g left join game_user_versions p on p.user_id=u.id
            """;

    // Bind status to the very row used for token checks. The request must still pass all JWT,
    // account, role and version checks before the filter exposes the snapshot to the controller.
    public GameIdentity identity(String email, boolean withStatus) {
        return jdbc.sql(withStatus ? PERSONAL + " where u.email=:email" : IDENTITY)
                .param("email", email)
                .query((rs, index) -> new GameIdentity(rs.getString("id"), UserRole.fromCode(rs.getInt("role")),
                        UserStatus.fromCode(rs.getInt("status")), rs.getLong("auth_version"),
                        rs.getObject("maintenance", Boolean.class), withStatus ? snapshot(rs, true) : null))
                .optional().orElseThrow(ResourceNotFoundException::new);
    }

    /**
     * Only guest requests still waiting for a database read can share it. Close the group
     * before starting SQL, so a later request cannot see a pre-maintenance snapshot.
     * Never share transaction-local changes or personal version counters.
     */
    public Status publicStatus() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return status(null);
        var batch = new CompletableFuture<Status>();
        var next = waiting.compareAndExchange(null, batch);
        if (next != null) return next.join();
        publicRead.lock();
        try {
            waiting.set(null);
            var result = status(null);
            batch.complete(result);
            return result;
        } catch (RuntimeException | Error failure) {
            batch.completeExceptionally(failure);
            throw failure;
        } finally {
            publicRead.unlock();
        }
    }

    public Status status(String user) {
        var statement = user == null ? jdbc.sql(GLOBAL) : jdbc.sql(PERSONAL + " where u.id=:user").param("user", user);
        return statement.query((rs, n) -> snapshot(rs, user != null)).single();
    }

    private static Status snapshot(ResultSet rs, boolean personal) throws SQLException {
        long rooms = personal ? rs.getLong("room_changes") : 0;
        return new Status(rs.getTimestamp("server_time").toInstant(), rs.getBoolean("maintenance"),
                rs.getLong("settings_version"), rs.getLong("features_version"),
                rs.getLong("lesson_rules_version"), rs.getLong("achievements_version"),
                personal ? rs.getLong("progress") : 0,
                personal ? combined(rs.getLong("notifications"), rooms) : 0,
                personal ? combined(rs.getLong("classrooms"), rooms) : 0);
    }

    // Revisions are opaque tokens compared for equality. Keep personal and class counters
    // separate so removing a membership cannot cancel out an increment in the same transaction.
    private static long combined(long personal, long rooms) {
        return ((personal & 0x7fff_ffffL) << 32) | (rooms & 0xffff_ffffL);
    }
}
