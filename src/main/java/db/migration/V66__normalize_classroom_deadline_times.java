package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.TimeZone;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V66__normalize_classroom_deadline_times extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws SQLException {
        var connection = context.getConnection();
        try (var statement = connection.createStatement()) {
            statement.execute("LOCK TABLE assignments, quizzes IN SHARE ROW EXCLUSIVE MODE");
            try (var rows = statement.executeQuery("""
                    SELECT EXISTS (SELECT 1 FROM assignments WHERE due_time IS NOT NULL)
                        OR EXISTS (SELECT 1 FROM quizzes WHERE due_time IS NOT NULL)
                    """)) {
                rows.next();
                if (!rows.getBoolean(1)) return;
            }
        }

        var legacyZone = context.getConfiguration().getPlaceholders().get("classroomDeadlineLegacyZone");
        if (legacyZone == null || legacyZone.isBlank()) {
            throw new FlywayException(
                    "Existing classroom deadline times require CLASSROOM_DEADLINE_LEGACY_ZONE (the old JVM time zone).");
        }

        var sourceZone = ZoneId.of(legacyZone.strip());
        normalize(connection, "assignments", sourceZone);
        normalize(connection, "quizzes", sourceZone);
    }

    private void normalize(Connection connection, String table, ZoneId sourceZone) throws SQLException {
        var utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        try (var query = connection.prepareStatement("SELECT id, due_time FROM " + table + " WHERE due_time IS NOT NULL");
             var update = connection.prepareStatement("UPDATE " + table + " SET due_time = ? WHERE id = ?")) {
            query.setFetchSize(256);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    // Hibernate previously read TIME with a UTC calendar, then converted it in the JVM zone.
                    var oldTime = rows.getTime(2, utc);
                    var localTime = Instant.ofEpochMilli(oldTime.getTime()).atZone(sourceZone).toLocalTime();
                    update.setObject(1, localTime);
                    update.setString(2, rows.getString(1));
                    update.executeUpdate();
                }
            }
        }
    }
}
