package edu.algoventure.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class FlywayCompatibilityIntegrationTest {
  private static final String SCRIPT = "V1__portal.sql";
  private static final int LEGACY = -194258262;
  private static final int CANONICAL = 1969684267;

  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate db;
  @Autowired org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy strategy;
  @TempDir Path temp;

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void upgradesBothV1HistoriesAndKeepsExistingData(boolean legacy) throws Exception {
    String schema = newSchema();
    try {
      var initial = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("1");
      if (legacy) {
        // Recreate exactly the shipped V1 from 8f0f539 in a temporary migration location.
        String sql = new ClassPathResource("db/migration/" + SCRIPT).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        Files.writeString(temp.resolve(SCRIPT), sql.replace(
            "'Active','Pending','Suspended','Deactive'", "'Active','Pending','Suspended'"));
        initial.locations("filesystem:" + temp.toAbsolutePath());
      }
      initial.load().migrate();
      assertEquals(legacy ? LEGACY : CANONICAL, checksum(schema, "1"));
      db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status) "
          + "VALUES ('existing-admin','existing@example.test','Existing admin','retained-hash','admin','Active')");
      db.update("INSERT INTO " + schema + ".classrooms(id,instructor_id,name,name_key,description,topic_id,level) "
          + "VALUES ('existing-class','existing-admin','Existing class','existing class','','sorting','basic')");

      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      assertEquals(CANONICAL, checksum(schema, "1"));
      assertEquals("retained-hash", db.queryForObject("SELECT password_hash FROM " + schema
          + ".app_users WHERE id='existing-admin'", String.class));
      assertEquals("existing-admin", db.queryForObject("SELECT instructor_id FROM " + schema
          + ".classrooms WHERE id='existing-class'", String.class));
      strategy.migrate(upgrade);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void leavesUnexpectedChecksumsToNormalFlywayValidation() {
    String schema = newSchema();
    try {
      var flyway = flyway(schema);
      strategy.migrate(flyway);
      db.update("UPDATE " + schema + ".custom_history SET checksum=42 WHERE version='1'");
      assertThrows(FlywayValidateException.class, () -> strategy.migrate(flyway));
      assertEquals(42, checksum(schema, "1"));

      db.update("UPDATE " + schema + ".custom_history SET checksum=? WHERE version='1'", LEGACY);
      db.update("UPDATE " + schema + ".custom_history SET checksum=43 WHERE version='2'");
      assertThrows(FlywayValidateException.class, () -> strategy.migrate(flyway));
      assertEquals(43, checksum(schema, "2"));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private Flyway flyway(String schema) {
    return Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").load();
  }

  @Test
  void upgradesLegacyPasswordResetV11WithoutLosingAccountsOrTokens() {
    String schema = newSchema();
    try {
      installLegacyPasswordResetV11(schema);
      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();

      assertEquals(431708847, checksum(schema, "11"));
      assertEquals("V11__add_deactive_user_status.sql", db.queryForObject(
          "SELECT script FROM " + schema + ".custom_history WHERE version='11'", String.class));
      assertEquals(750047140, db.queryForObject(
          "SELECT checksum FROM " + schema + ".legacy_v11_flyway_history WHERE version='11'", Integer.class));
      assertEquals("V11__password_reset_tokens.sql", db.queryForObject(
          "SELECT script FROM " + schema + ".legacy_v11_flyway_history WHERE version='11'", String.class));
      assertEquals("retained-hash", db.queryForObject(
          "SELECT password_hash FROM " + schema + ".app_users WHERE id='existing-admin'", String.class));
      assertEquals("old-token-hash", db.queryForObject("SELECT token_hash FROM " + schema
          + ".legacy_password_reset_tokens_v11 WHERE id='legacy-reset'", String.class));
      assertEquals(0, db.queryForObject("SELECT count(*) FROM " + schema + ".password_reset_tokens", Integer.class));
      db.update("INSERT INTO " + schema
          + ".password_reset_tokens(id,user_id,token_hash,account_version,created_at,expires_at) "
          + "VALUES (?, 'existing-admin', 'current-token-hash', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '1 hour')",
          UUID.randomUUID());
      strategy.migrate(upgrade);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
      assertEquals(1, db.queryForObject("SELECT count(*) FROM " + schema + ".password_reset_tokens", Integer.class));
      assertEquals(1, db.queryForObject("SELECT count(*) FROM " + schema + ".legacy_v11_flyway_history", Integer.class));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"checksum", "script", "schema", "status"})
  void rejectsUnexpectedLegacyV11AndRollsBackPartialChanges(String invalid) {
    String schema = newSchema();
    try {
      installLegacyPasswordResetV11(schema);
      switch (invalid) {
        case "checksum" -> db.update("UPDATE " + schema + ".custom_history SET checksum=42 WHERE version='11'");
        case "script" -> db.update("UPDATE " + schema + ".custom_history SET script='V11__other.sql' WHERE version='11'");
        case "schema" -> db.execute("ALTER TABLE " + schema + ".password_reset_tokens ADD COLUMN unexpected INTEGER");
        case "status" -> {
          db.execute("ALTER TABLE " + schema + ".app_users DROP CONSTRAINT app_users_status_check");
          db.update("UPDATE " + schema + ".app_users SET status='Unknown' WHERE id='existing-admin'");
        }
        default -> throw new IllegalArgumentException(invalid);
      }
      assertThrows(RuntimeException.class, () -> strategy.migrate(flyway(schema)));
      assertEquals("checksum".equals(invalid) ? 42 : 750047140, checksum(schema, "11"));
      assertEquals("old-token-hash", db.queryForObject(
          "SELECT token_hash FROM " + schema + ".password_reset_tokens WHERE id='legacy-reset'", String.class));
      assertEquals(0, db.queryForObject("""
          SELECT count(*) FROM information_schema.tables WHERE table_schema=?
            AND table_name IN ('legacy_v11_flyway_history','legacy_password_reset_tokens_v11')
          """, Integer.class, schema));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private void installLegacyPasswordResetV11(String schema) {
    Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("10").load().migrate();
    // Reproduce the old branch's real SQL, while its V1-V10 history is already installed.
    Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history")
        .locations("classpath:fixtures/legacy-password-reset-v11").ignoreMigrationPatterns("*:missing").load().migrate();
    assertEquals(750047140, checksum(schema, "11"));
    db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status) "
        + "VALUES ('existing-admin','existing@example.test','Existing admin','retained-hash','admin','Active')");
    db.update("INSERT INTO " + schema + ".password_reset_tokens(id,user_id,token_hash,expires_at) "
        + "VALUES ('legacy-reset','existing-admin','old-token-hash', CURRENT_TIMESTAMP + INTERVAL '1 hour')");
  }

  private int checksum(String schema, String version) {
    return db.queryForObject("SELECT checksum FROM " + schema + ".custom_history WHERE version=?", Integer.class, version);
  }

  private String newSchema() {
    return "compat_" + UUID.randomUUID().toString().replace("-", "");
  }
}
