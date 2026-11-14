package edu.algoventure.config;

import java.sql.SQLException;
import java.util.Arrays;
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

  @Bean
  FlywayMigrationStrategy compatibleFlywayMigration() {
    return flyway -> {
      alignKnownV1Checksum(flyway);
      var ignored = Arrays.stream(flyway.info().all())
          .filter(migration -> migration.getState() == MigrationState.IGNORED)
          .toList();
      // Password reset shipped V25 and V27 before registration. Apply the original V24 once.
      if (ignored.size() == 1 && REGISTRATION_VERSION.equals(ignored.getFirst().getVersion())
          && REGISTRATION_SCRIPT.equals(ignored.getFirst().getScript())) {
        Flyway.configure().configuration(flyway.getConfiguration()).outOfOrder(true).load().migrate();
      } else {
        flyway.migrate();
      }
    };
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

  private static String quoteIdentifier(String identifier) {
    return "\"" + identifier.replace("\"", "\"\"") + "\"";
  }
}
