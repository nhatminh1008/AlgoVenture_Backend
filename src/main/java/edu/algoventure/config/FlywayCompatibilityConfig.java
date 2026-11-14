package edu.algoventure.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.flywaydb.core.Flyway;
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
  private static final int LEGACY_CHECKSUM = -194258262;
  private static final int CANONICAL_CHECKSUM = 1969684267;
  private static final MigrationVersion V11 = MigrationVersion.fromVersion("11");
  private static final String LEGACY_V11_SCRIPT = "V11__password_reset_tokens.sql";
  private static final int LEGACY_V11_CHECKSUM = 750047140;
  private static final String CANONICAL_V11_SCRIPT = "V11__add_deactive_user_status.sql";
  private static final int CANONICAL_V11_CHECKSUM = 431708847;

  @Bean
  FlywayMigrationStrategy compatibleFlywayMigration() {
    return flyway -> {
      alignKnownV1Checksum(flyway);
      upgradeKnownLegacyV11(flyway);
      flyway.migrate();
    };
  }

  private void alignKnownV1Checksum(Flyway flyway) {
    // 8f0f539 changed only the initial status check. V11 recreates that constraint for both histories.
    boolean knownMismatch = java.util.Arrays.stream(flyway.info().all()).anyMatch(migration ->
        V1.equals(migration.getVersion()) && SCRIPT.equals(migration.getScript())
            && Objects.equals(migration.getAppliedChecksum(), LEGACY_CHECKSUM)
            && Objects.equals(migration.getResolvedChecksum(), CANONICAL_CHECKSUM));
    if (!knownMismatch) return;

    var configuration = flyway.getConfiguration();
    try (var connection = configuration.getDataSource().getConnection()) {
      String schema = configuration.getDefaultSchema();
      if (schema == null) {
        String[] schemas = configuration.getSchemas();
        schema = schemas.length == 0 ? connection.getSchema() : schemas[0];
      }
      String history = quoteIdentifier(schema) + "." + quoteIdentifier(configuration.getTable());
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
    boolean knownMismatch = java.util.Arrays.stream(migrations).anyMatch(migration ->
        V11.equals(migration.getVersion())
            && Objects.equals(migration.getAppliedChecksum(), LEGACY_V11_CHECKSUM)
            && Objects.equals(migration.getResolvedChecksum(), CANONICAL_V11_CHECKSUM));
    if (!knownMismatch) return;
    // Leave unrelated changes to normal Flyway validation before changing this history.
    if (java.util.Arrays.stream(migrations).anyMatch(migration ->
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
          update.setInt(4, (int) java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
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
