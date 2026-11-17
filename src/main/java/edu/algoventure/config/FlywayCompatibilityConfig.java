package edu.algoventure.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.MigrationVersion;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

@Configuration(proxyBeanMethods = false)
public class FlywayCompatibilityConfig {
    private static final MigrationVersion V1 = MigrationVersion.fromVersion("1");
    private static final String SCRIPT = "V1__portal.sql";
    private static final MigrationVersion REGISTRATION_VERSION = MigrationVersion.fromVersion("24");
    private static final String REGISTRATION_SCRIPT = "V24__registration_email_verification.sql";
    private static final MigrationVersion OIDC_VERSION = MigrationVersion.fromVersion("26");
    private static final String OIDC_SCRIPT = "V26__google_oidc_identities.sql";
    private static final int OIDC_CHECKSUM = 953681239;
    private static final String PASSWORD_RESET_OTP_SCRIPT = "V25__password_reset_otp.sql";
    private static final int PASSWORD_RESET_OTP_CHECKSUM = 2112997907;
    private static final MigrationVersion RATE_LIMITS_VERSION = MigrationVersion.fromVersion("27");
    private static final String RATE_LIMITS_SCRIPT = "V27__password_reset_rate_limits.sql";
    private static final int RATE_LIMITS_CHECKSUM = -189430541;
    private static final int LEGACY_CHECKSUM = -194258262;
    private static final int CANONICAL_CHECKSUM = 1969684267;
    private static final MigrationVersion V11 = MigrationVersion.fromVersion("11");
    private static final String LEGACY_V11_SCRIPT = "V11__password_reset_tokens.sql";
    private static final int LEGACY_V11_CHECKSUM = 750047140;
    private static final String CANONICAL_V11_SCRIPT = "V11__add_deactive_user_status.sql";
    private static final int CANONICAL_V11_CHECKSUM = 431708847;
    private static final String LEGACY_CONSOLIDATION_SCRIPT = "V24__consolidate_game_persistence.sql";
    private static final String CONSOLIDATION_SCRIPT = "V28__consolidate_game_persistence.sql";
    private static final MigrationVersion CONSOLIDATION_VERSION = MigrationVersion.fromVersion("28");
    private static final int CONSOLIDATION_CHECKSUM = 83859091;
    private static final MigrationVersion TIMER_VERSION = MigrationVersion.fromVersion("29");
    private static final String TIMER_SCRIPT = "V29__snapshot_game_challenge_time_limit.sql";
    private static final int TIMER_CHECKSUM = -394724301;
    private static final MigrationVersion CLASSROOM_TOPICS_VERSION = MigrationVersion.fromVersion("29.1");
    private static final String LEGACY_CLASSROOM_TOPICS_SCRIPT = "V29__add_classroom_topic_ids.sql";
    private static final String CLASSROOM_TOPICS_SCRIPT = "V29_1__add_classroom_topic_ids.sql";
    private static final int CLASSROOM_TOPICS_CHECKSUM = -1633392898;
    private static final RenamedMigration GOOGLE_LINKS = new RenamedMigration("30", "32",
            "V30__link_google_accounts.sql", "V32__link_google_accounts.sql", 822775446);
    private static final RenamedMigration GOOGLE_ONBOARDING = new RenamedMigration("31", "33",
            "V31__account_usernames_and_google_onboarding.sql", "V33__account_usernames_and_google_onboarding.sql",
            1713427693);
    private static final RenamedMigration ASSIGNMENT_DRAFT_ARCHIVE = new RenamedMigration("36", "37",
            "V36__archive_assignment_template_drafts.sql", "V37__archive_assignment_template_drafts.sql", -769487633);
    private static final RenamedMigration ASSIGNMENT_UNIQUE_TITLE = new RenamedMigration("37", "38",
            "V37__unique_assignment_template_titles.sql", "V38__unique_assignment_template_titles.sql", -1824393842);
    private static final MigrationVersion BUBBLE_ACTIONS_VERSION = MigrationVersion.fromVersion("36");
    private static final String BUBBLE_ACTIONS_SCRIPT = "V36__bubble_next_actions.sql";
    private static final int BUBBLE_ACTIONS_CHECKSUM = 907379865;
    private static final Map<String, SqlMigration> CLASSROOM_BACKFILL = Map.of(
            "29.1", new SqlMigration(CLASSROOM_TOPICS_SCRIPT, CLASSROOM_TOPICS_CHECKSUM),
            "30", new SqlMigration("V30__align_algorithm_topics_and_allow_topic_free_classrooms.sql", -1192588949),
            "31", new SqlMigration("V31__drop_classroom_topic_columns.sql", 333337809));
    private static final Map<String, String> AUTH_BACKFILL = Map.of(
            "24", REGISTRATION_SCRIPT,
            "25", PASSWORD_RESET_OTP_SCRIPT,
            "26", OIDC_SCRIPT,
            "27", RATE_LIMITS_SCRIPT);

    @Bean
    FlywayMigrationStrategy compatibleFlywayMigration() {
        return flyway -> {
            alignKnownV1Checksum(flyway);
            upgradeKnownLegacyV11(flyway);
            alignKnownConsolidationVersion(flyway);
            alignKnownClassroomTopicsVersion(flyway);
            alignKnownGoogleVersions(flyway);
            // Move the old V37 row first so V36 can take its canonical V37 slot.
            alignRenamedMigrations(flyway, List.of(ASSIGNMENT_UNIQUE_TITLE, ASSIGNMENT_DRAFT_ARCHIVE));
            var info = flyway.info();
            var ignored = Arrays.stream(info.all())
                    .filter(migration -> migration.getState() == MigrationState.IGNORED)
                    .toList();
            boolean registrationGap = ignored.size() == 1
                    && REGISTRATION_VERSION.equals(ignored.getFirst().getVersion())
                    && REGISTRATION_SCRIPT.equals(ignored.getFirst().getScript());
            boolean timerGap = ignored.stream().anyMatch(FlywayCompatibilityConfig::isKnownTimerGap)
                    && Arrays.stream(info.applied()).anyMatch(migration -> CLASSROOM_TOPICS_VERSION.equals(migration.getVersion())
                    && CLASSROOM_TOPICS_SCRIPT.equals(migration.getScript())
                    && Objects.equals(migration.getAppliedChecksum(), CLASSROOM_TOPICS_CHECKSUM)
                    && migration.getState().isApplied() && !migration.getState().isFailed());
            // A local classroom history can need both the timer and the V26 auth backfill.
            boolean consolidatedAuthGap = !ignored.isEmpty() && ignored.stream().allMatch(migration ->
                    isKnownAuthGap(migration) || (timerGap && isKnownTimerGap(migration)))
                    && hasAppliedSql(flyway, "28", CONSOLIDATION_SCRIPT, CONSOLIDATION_CHECKSUM);
            var current = info.current();
            boolean passwordResetAuthGap = !ignored.isEmpty() && current != null
                    && RATE_LIMITS_VERSION.equals(current.getVersion())
                    && ignored.stream().allMatch(migration -> isKnownAuthGap(migration)
                    && (REGISTRATION_VERSION.equals(migration.getVersion()) || OIDC_VERSION.equals(migration.getVersion())))
                    && hasAppliedSql(flyway, "25", PASSWORD_RESET_OTP_SCRIPT, PASSWORD_RESET_OTP_CHECKSUM)
                    && hasAppliedSql(flyway, "27", RATE_LIMITS_SCRIPT, RATE_LIMITS_CHECKSUM);
            // Google SQL installed on the branch that used V30/V31 can precede these classroom migrations.
            boolean googleClassroomGap = ignored.stream().anyMatch(FlywayCompatibilityConfig::isKnownClassroomGap)
                    && ignored.stream().allMatch(migration -> isKnownClassroomGap(migration)
                    || (OIDC_VERSION.equals(migration.getVersion()) && isKnownAuthGap(migration)))
                    && hasAppliedSql(flyway, GOOGLE_LINKS.version(), GOOGLE_LINKS.script(), GOOGLE_LINKS.checksum())
                    && hasAppliedSql(flyway, "28", CONSOLIDATION_SCRIPT, CONSOLIDATION_CHECKSUM)
                    && hasAppliedSql(flyway, "29", TIMER_SCRIPT, TIMER_CHECKSUM);
            boolean bubbleActionsGap = ignored.size() == 1 && BUBBLE_ACTIONS_VERSION.equals(ignored.getFirst().getVersion())
                    && BUBBLE_ACTIONS_SCRIPT.equals(ignored.getFirst().getScript())
                    && Objects.equals(ignored.getFirst().getResolvedChecksum(), BUBBLE_ACTIONS_CHECKSUM)
                    && hasAppliedSql(flyway, ASSIGNMENT_DRAFT_ARCHIVE.version(), ASSIGNMENT_DRAFT_ARCHIVE.script(),
                            ASSIGNMENT_DRAFT_ARCHIVE.checksum());
            if (registrationGap || consolidatedAuthGap || passwordResetAuthGap || googleClassroomGap
                    || bubbleActionsGap || (timerGap && ignored.size() == 1)) {
                Flyway.configure().configuration(flyway.getConfiguration()).outOfOrder(true).load().migrate();
            } else {
                flyway.migrate();
            }
        };
    }

    private static boolean isKnownAuthGap(MigrationInfo migration) {
        var version = migration.getVersion();
        if (version == null) return false;
        String script = AUTH_BACKFILL.get(version.getVersion());
        if (script == null || !script.equals(migration.getScript())) return false;
        return !OIDC_VERSION.equals(version) || Objects.equals(migration.getResolvedChecksum(), OIDC_CHECKSUM);
    }

    private static boolean isKnownTimerGap(MigrationInfo migration) {
        return TIMER_VERSION.equals(migration.getVersion()) && TIMER_SCRIPT.equals(migration.getScript())
                && Objects.equals(migration.getResolvedChecksum(), TIMER_CHECKSUM);
    }

    private static boolean isKnownClassroomGap(MigrationInfo migration) {
        var version = migration.getVersion();
        if (version == null) return false;
        var known = CLASSROOM_BACKFILL.get(version.getVersion());
        return known != null && known.script().equals(migration.getScript())
                && Objects.equals(migration.getResolvedChecksum(), known.checksum());
    }

    private void alignKnownGoogleVersions(Flyway flyway) {
        if (alignRenamedMigrations(flyway, List.of(GOOGLE_LINKS, GOOGLE_ONBOARDING))) {
            LoggerFactory.getLogger(FlywayCompatibilityConfig.class)
                    .info("Aligned the known legacy Google migrations with V32/V33 without re-running their SQL");
        }
    }

    private boolean alignRenamedMigrations(Flyway flyway, List<RenamedMigration> renamed) {
        var resolved = Arrays.asList(flyway.info().all());
        if (renamed.stream().anyMatch(migration -> resolved.stream().noneMatch(migration::matchesResolved))) return false;

        try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            String history = historyTable(flyway, connection);
            if (!historyExists(connection, history)) return false;
            try (var lock = connection.createStatement()) {
                lock.execute("LOCK TABLE " + history + " IN SHARE ROW EXCLUSIVE MODE");
            }
            boolean changed = false;
            for (var migration : renamed) {
                changed |= alignRenamedMigration(connection, history, migration);
            }
            connection.commit();
            return changed;
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not align the known renamed migrations", ex);
        }
    }

    private boolean alignRenamedMigration(Connection connection, String history, RenamedMigration migration)
            throws SQLException {
        try (var query = connection.prepareStatement("SELECT checksum, type, success FROM " + history
                + " WHERE version=? AND script=?")) {
            query.setString(1, migration.legacyVersion());
            query.setString(2, migration.legacyScript());
            try (var row = query.executeQuery()) {
                if (!row.next()) return false;
                if (!Objects.equals(row.getObject("checksum"), migration.checksum())
                        || !"SQL".equals(row.getString("type")) || !row.getBoolean("success") || row.next()) {
                    throw new IllegalStateException("Unrecognized legacy migration " + migration.legacyScript());
                }
            }
        }
        try (var query = connection.prepareStatement("SELECT 1 FROM " + history + " WHERE version=?")) {
            query.setString(1, migration.version());
            try (var row = query.executeQuery()) {
                if (row.next()) {
                    throw new IllegalStateException("Both " + migration.legacyScript() + " and " + migration.script()
                            + " are recorded");
                }
            }
        }
        try (var update = connection.prepareStatement("UPDATE " + history
                + " SET version=?, script=? WHERE version=? AND script=? AND checksum=? AND type='SQL' AND success")) {
            update.setString(1, migration.version());
            update.setString(2, migration.script());
            update.setString(3, migration.legacyVersion());
            update.setString(4, migration.legacyScript());
            update.setInt(5, migration.checksum());
            if (update.executeUpdate() != 1) {
                throw new IllegalStateException("Legacy migration history changed concurrently");
            }
        }
        return true;
    }

    private record SqlMigration(String script, int checksum) {
    }

    private record RenamedMigration(String legacyVersion, String version, String legacyScript, String script, int checksum) {
        boolean matchesResolved(MigrationInfo migration) {
            return MigrationVersion.fromVersion(version).equals(migration.getVersion())
                    && Objects.equals(migration.getResolvedChecksum(), checksum)
                    && (script.equals(migration.getScript())
                        || migration.getPhysicalLocation().replace('\\', '/').endsWith("/" + script));
        }
    }

    private void alignKnownClassroomTopicsVersion(Flyway flyway) {
        var migrations = Arrays.asList(flyway.info().all());
        boolean knownTimer = migrations.stream().anyMatch(migration -> TIMER_VERSION.equals(migration.getVersion())
                && Objects.equals(migration.getResolvedChecksum(), TIMER_CHECKSUM));
        boolean knownTopics = migrations.stream().anyMatch(migration -> CLASSROOM_TOPICS_VERSION.equals(migration.getVersion())
                && CLASSROOM_TOPICS_SCRIPT.equals(migration.getScript())
                && Objects.equals(migration.getResolvedChecksum(), CLASSROOM_TOPICS_CHECKSUM));
        if (!knownTimer || !knownTopics) return;

        try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            String history = historyTable(flyway, connection);
            if (!historyExists(connection, history)) return;
            try (var lock = connection.createStatement()) {
                lock.execute("LOCK TABLE " + history + " IN SHARE ROW EXCLUSIVE MODE");
            }
            try (var query = connection.prepareStatement("SELECT checksum, type, success FROM " + history
                    + " WHERE version='29' AND script=?")) {
                query.setString(1, LEGACY_CLASSROOM_TOPICS_SCRIPT);
                try (var row = query.executeQuery()) {
                    if (!row.next()) return;
                    if (!Objects.equals(row.getObject("checksum"), CLASSROOM_TOPICS_CHECKSUM)
                            || !"SQL".equals(row.getString("type")) || !row.getBoolean("success") || row.next()) {
                        throw new IllegalStateException("Unrecognized legacy V29 classroom topic history");
                    }
                }
            }
            try (var check = connection.createStatement();
                 var row = check.executeQuery("SELECT 1 FROM " + history + " WHERE version='29.1'")) {
                if (row.next()) throw new IllegalStateException("Both legacy classroom V29 and V29.1 are recorded");
            }
            try (var update = connection.prepareStatement("UPDATE " + history
                    + " SET version='29.1', script=? WHERE version='29' AND script=? AND checksum=? AND type='SQL' AND success")) {
                update.setString(1, CLASSROOM_TOPICS_SCRIPT);
                update.setString(2, LEGACY_CLASSROOM_TOPICS_SCRIPT);
                update.setInt(3, CLASSROOM_TOPICS_CHECKSUM);
                if (update.executeUpdate() != 1)
                    throw new IllegalStateException("Legacy V29 classroom topic history changed concurrently");
            }
            connection.commit();
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not align the known V29 classroom topic history", ex);
        }
    }

    private void alignKnownConsolidationVersion(Flyway flyway) {
        boolean knownResolved = Arrays.stream(flyway.info().all()).anyMatch(migration ->
                CONSOLIDATION_VERSION.equals(migration.getVersion())
                        && CONSOLIDATION_SCRIPT.equals(migration.getScript())
                        && Objects.equals(migration.getResolvedChecksum(), CONSOLIDATION_CHECKSUM));
        if (!knownResolved) return;

        try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            String history = historyTable(flyway, connection);
            if (!historyExists(connection, history)) return;
            // Serialize the narrowly scoped history correction. Never repair checksums,
            // delete rows, or re-execute consolidation against an already consolidated DB.
            try (var lock = connection.createStatement()) {
                lock.execute("LOCK TABLE " + history + " IN SHARE ROW EXCLUSIVE MODE");
            }
            try (var legacy = connection.prepareStatement(
                    "SELECT checksum, type, success FROM " + history + " WHERE version='24' AND script=?")) {
                legacy.setString(1, LEGACY_CONSOLIDATION_SCRIPT);
                try (var row = legacy.executeQuery()) {
                    if (!row.next()) return;
                    if (!Objects.equals(row.getObject("checksum"), CONSOLIDATION_CHECKSUM)
                            || !"SQL".equals(row.getString("type")) || !row.getBoolean("success")) {
                        throw new IllegalStateException("Unrecognized legacy V24 consolidation history; migration was not changed");
                    }
                    if (row.next()) throw new IllegalStateException("Duplicate legacy V24 consolidation history");
                }
            }
            try (var check = connection.createStatement();
                 var row = check.executeQuery("SELECT 1 FROM " + history + " WHERE version='28'")) {
                if (row.next())
                    throw new IllegalStateException("Both legacy V24 consolidation and V28 are recorded; migration was not changed");
            }
            try (var update = connection.prepareStatement("""
                    UPDATE %s SET version='28', script=?
                    WHERE version='24' AND script=? AND type='SQL' AND success AND checksum=?
                    """.formatted(history))) {
                update.setString(1, CONSOLIDATION_SCRIPT);
                update.setString(2, LEGACY_CONSOLIDATION_SCRIPT);
                update.setInt(3, CONSOLIDATION_CHECKSUM);
                if (update.executeUpdate() != 1)
                    throw new IllegalStateException("Legacy consolidation history changed concurrently");
            }
            connection.commit();
            LoggerFactory.getLogger(FlywayCompatibilityConfig.class)
                    .info("Aligned the known legacy consolidation migration from V24 to V28 without re-running its SQL");
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not align the known V24 consolidation history", ex);
        }
    }

    private boolean hasAppliedSql(Flyway flyway, String version, String script, int checksum) {
        try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
            String history = historyTable(flyway, connection);
            if (!historyExists(connection, history)) return false;
            try (var query = connection.prepareStatement("SELECT 1 FROM " + history
                    + " WHERE version=? AND script=? AND type='SQL' AND success AND checksum=?")) {
                query.setString(1, version);
                query.setString(2, script);
                query.setInt(3, checksum);
                try (var result = query.executeQuery()) {
                    return result.next();
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not inspect applied migration history", ex);
        }
    }

    private static String historyTable(Flyway flyway, Connection connection) throws SQLException {
        var configuration = flyway.getConfiguration();
        String schema = configuration.getDefaultSchema();
        if (schema == null) {
            String[] schemas = configuration.getSchemas();
            schema = schemas.length == 0 ? connection.getSchema() : schemas[0];
        }
        return quoteIdentifier(schema) + "." + quoteIdentifier(configuration.getTable());
    }

    private static boolean historyExists(Connection connection, String history) throws SQLException {
        try (var query = connection.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) {
            query.setString(1, history);
            try (var result = query.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private void alignKnownV1Checksum(Flyway flyway) {
        // 8f0f539 changed only the initial status check. V11 recreates that constraint for both histories.
        boolean knownMismatch = Arrays.stream(flyway.info().all()).anyMatch(migration ->
                V1.equals(migration.getVersion()) && SCRIPT.equals(migration.getScript())
                        && Objects.equals(migration.getAppliedChecksum(), LEGACY_CHECKSUM)
                        && Objects.equals(migration.getResolvedChecksum(), CANONICAL_CHECKSUM));
        if (!knownMismatch) return;

        var configuration = flyway.getConfiguration();
        try (var connection = configuration.getDataSource().getConnection()) {
            String history = historyTable(flyway, connection);
            try (var update = connection.prepareStatement("""
                    UPDATE %s SET checksum = ?
                    WHERE version = ? AND script = ? AND type = 'SQL' AND success AND checksum = ?
                    """.formatted(history))) {
                update.setInt(1, CANONICAL_CHECKSUM);
                update.setString(2, V1.getVersion());
                update.setString(3, SCRIPT);
                update.setInt(4, LEGACY_CHECKSUM);
                int changed = update.executeUpdate();
                if (!connection.getAutoCommit()) connection.commit();
                if (changed > 0) {
                    LoggerFactory.getLogger(FlywayCompatibilityConfig.class)
                            .info("Aligned the known legacy checksum for {}", SCRIPT);
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not align the known V1 Flyway checksum", ex);
        }
    }

    private void upgradeKnownLegacyV11(Flyway flyway) {
        var migrations = flyway.info().all();
        boolean knownMismatch = Arrays.stream(migrations).anyMatch(migration ->
                V11.equals(migration.getVersion())
                        && Objects.equals(migration.getAppliedChecksum(), LEGACY_V11_CHECKSUM)
                        && Objects.equals(migration.getResolvedChecksum(), CANONICAL_V11_CHECKSUM));
        if (!knownMismatch) return;
        // Leave unrelated changes to normal Flyway validation before changing this history.
        if (Arrays.stream(migrations).anyMatch(migration ->
                !V11.equals(migration.getVersion()) && migration.getAppliedChecksum() != null
                        && migration.getResolvedChecksum() != null
                        && !Objects.equals(migration.getAppliedChecksum(), migration.getResolvedChecksum()))) return;

        var configuration = flyway.getConfiguration();
        try (var connection = configuration.getDataSource().getConnection()) {
            String schema = configuration.getDefaultSchema();
            if (schema == null) {
                String[] schemas = configuration.getSchemas();
                schema = schemas.length == 0 ? connection.getSchema() : schemas[0];
            }
            String prefix = quoteIdentifier(schema) + ".";
            String history = prefix + quoteIdentifier(configuration.getTable());
            connection.setAutoCommit(false);
            try {
                // Recheck the actual applied script under a row lock; a checksum alone is insufficient.
                try (var query = connection.prepareStatement("""
                        SELECT installed_rank FROM %s
                        WHERE version = '11' AND script = ? AND checksum = ? AND type = 'SQL' AND success
                        FOR UPDATE
                        """.formatted(history))) {
                    query.setString(1, LEGACY_V11_SCRIPT);
                    query.setInt(2, LEGACY_V11_CHECKSUM);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next()) {
                            connection.rollback();
                            return;
                        }
                    }
                }
                requireLegacyResetTokenTable(connection, schema);
                try (var path = connection.prepareStatement("SELECT set_config('search_path', ?, true)")) {
                    path.setString(1, quoteIdentifier(schema));
                    path.execute();
                }
                long started = System.nanoTime();
                try (var sql = connection.createStatement()) {
                    // Preserve the original history and tokens before applying the current V11 operation.
                    sql.execute("CREATE TABLE " + prefix + "legacy_v11_flyway_history AS SELECT * FROM "
                            + history + " WHERE version = '11'");
                    sql.execute("ALTER TABLE " + prefix
                            + "password_reset_tokens RENAME TO legacy_password_reset_tokens_v11");
                    sql.execute("ALTER TABLE " + prefix + "legacy_password_reset_tokens_v11 RENAME CONSTRAINT "
                            + "password_reset_tokens_pkey TO legacy_password_reset_tokens_v11_pkey");
                }
                ScriptUtils.executeSqlScript(connection,
                        new ClassPathResource("db/migration/" + CANONICAL_V11_SCRIPT));
                try (var update = connection.prepareStatement("""
                        UPDATE %s SET description = ?, script = ?, checksum = ?, installed_by = current_user,
                          installed_on = CURRENT_TIMESTAMP, execution_time = ?
                        WHERE version = '11' AND script = ? AND checksum = ? AND type = 'SQL' AND success
                        """.formatted(history))) {
                    update.setString(1, "add deactive user status");
                    update.setString(2, CANONICAL_V11_SCRIPT);
                    update.setInt(3, CANONICAL_V11_CHECKSUM);
                    update.setInt(4, (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                    update.setString(5, LEGACY_V11_SCRIPT);
                    update.setInt(6, LEGACY_V11_CHECKSUM);
                    if (update.executeUpdate() != 1) throw new SQLException("Legacy V11 history changed concurrently");
                }
                connection.commit();
                LoggerFactory.getLogger(FlywayCompatibilityConfig.class)
                        .info("Upgraded legacy password-reset V11; original history and tokens are preserved in schema {}", schema);
            } catch (SQLException | RuntimeException ex) {
                connection.rollback();
                throw new IllegalStateException("Could not upgrade the known legacy password-reset V11", ex);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not upgrade the known legacy password-reset V11", ex);
        }
    }

    private static void requireLegacyResetTokenTable(Connection connection, String schema) throws SQLException {
        Map<String, String> columns = new HashMap<>();
        try (var query = connection.prepareStatement("""
                SELECT column_name, data_type, character_maximum_length
                FROM information_schema.columns WHERE table_schema = ? AND table_name = 'password_reset_tokens'
                """)) {
            query.setString(1, schema);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String type = rows.getString("data_type");
                    if ("character varying".equals(type)) type += "(" + rows.getInt("character_maximum_length") + ")";
                    columns.put(rows.getString("column_name"), type);
                }
            }
        }
        if (!columns.equals(Map.of(
                "id", "character varying(36)", "user_id", "character varying(36)",
                "token_hash", "character varying(64)", "expires_at", "timestamp with time zone",
                "used_at", "timestamp with time zone", "created_at", "timestamp with time zone"))) {
            throw new IllegalStateException("Legacy V11 password_reset_tokens has an unexpected schema; no changes were applied");
        }
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
