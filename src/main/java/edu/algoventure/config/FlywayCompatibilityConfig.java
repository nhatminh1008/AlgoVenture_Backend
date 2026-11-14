package edu.algoventure.config;

import java.sql.SQLException;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.MigrationVersion;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FlywayCompatibilityConfig {
  private static final MigrationVersion V1 = MigrationVersion.fromVersion("1");
  private static final String SCRIPT = "V1__portal.sql";
  private static final MigrationVersion REGISTRATION_VERSION = MigrationVersion.fromVersion("24");
  private static final String REGISTRATION_SCRIPT = "V24__registration_email_verification.sql";
  private static final int LEGACY_CHECKSUM = -194258262;
  private static final int CANONICAL_CHECKSUM = 1969684267;
  private static final String LEGACY_CONSOLIDATION_SCRIPT = "V24__consolidate_game_persistence.sql";
  private static final String CONSOLIDATION_SCRIPT = "V28__consolidate_game_persistence.sql";
  private static final MigrationVersion CONSOLIDATION_VERSION = MigrationVersion.fromVersion("28");
  private static final int CONSOLIDATION_CHECKSUM = 83859091;
  private static final Map<String, String> AUTH_BACKFILL = Map.of(
      "24", REGISTRATION_SCRIPT,
      "25", "V25__password_reset_otp.sql",
      "27", "V27__password_reset_rate_limits.sql");

  @Bean
  FlywayMigrationStrategy compatibleFlywayMigration() {
    return flyway -> {
      alignKnownV1Checksum(flyway);
      alignKnownConsolidationVersion(flyway);
      var ignored = Arrays.stream(flyway.info().all())
          .filter(migration -> migration.getState() == MigrationState.IGNORED)
          .toList();
      // Password reset shipped before registration. A separate branch also shipped
      // consolidation as V24 without these auth migrations. Permit only those gaps;
      // checking persisted V28 also makes a retry after an interrupted backfill safe.
      boolean registrationGap = ignored.size() == 1
          && REGISTRATION_VERSION.equals(ignored.getFirst().getVersion())
          && REGISTRATION_SCRIPT.equals(ignored.getFirst().getScript());
      boolean consolidatedAuthGap = !ignored.isEmpty() && ignored.stream().allMatch(migration ->
          migration.getVersion() != null && Objects.equals(migration.getScript(),
              AUTH_BACKFILL.get(migration.getVersion().getVersion()))) && hasKnownConsolidation(flyway);
      if (registrationGap || consolidatedAuthGap) {
        Flyway.configure().configuration(flyway.getConfiguration()).outOfOrder(true).load().migrate();
      } else {
        flyway.migrate();
      }
    };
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
        if (row.next()) throw new IllegalStateException("Both legacy V24 consolidation and V28 are recorded; migration was not changed");
      }
      try (var update = connection.prepareStatement("""
          UPDATE %s SET version='28', script=?
          WHERE version='24' AND script=? AND type='SQL' AND success AND checksum=?
          """.formatted(history))) {
        update.setString(1, CONSOLIDATION_SCRIPT);
        update.setString(2, LEGACY_CONSOLIDATION_SCRIPT);
        update.setInt(3, CONSOLIDATION_CHECKSUM);
        if (update.executeUpdate() != 1) throw new IllegalStateException("Legacy consolidation history changed concurrently");
      }
      connection.commit();
      LoggerFactory.getLogger(FlywayCompatibilityConfig.class)
          .info("Aligned the known legacy consolidation migration from V24 to V28 without re-running its SQL");
    } catch (SQLException ex) {
      throw new IllegalStateException("Could not align the known V24 consolidation history", ex);
    }
  }

  private boolean hasKnownConsolidation(Flyway flyway) {
    try (var connection = flyway.getConfiguration().getDataSource().getConnection()) {
      String history = historyTable(flyway, connection);
      if (!historyExists(connection, history)) return false;
      try (var query = connection.prepareStatement("SELECT 1 FROM " + history
          + " WHERE version='28' AND script=? AND type='SQL' AND success AND checksum=?")) {
        query.setString(1, CONSOLIDATION_SCRIPT);
        query.setInt(2, CONSOLIDATION_CHECKSUM);
        try (var result = query.executeQuery()) {
          return result.next();
        }
      }
    } catch (SQLException ex) {
      throw new IllegalStateException("Could not inspect consolidation history", ex);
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

  private static String quoteIdentifier(String identifier) {
    return "\"" + identifier.replace("\"", "\"\"") + "\"";
  }
}
