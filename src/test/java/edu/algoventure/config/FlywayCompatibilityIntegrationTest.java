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

  private int checksum(String schema, String version) {
    return db.queryForObject("SELECT checksum FROM " + schema + ".custom_history WHERE version=?", Integer.class, version);
  }

  private String newSchema() {
    return "compat_" + UUID.randomUUID().toString().replace("-", "");
  }
}
