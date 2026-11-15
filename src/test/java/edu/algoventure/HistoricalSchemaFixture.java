package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs historical SQL on its actual schema, and current application code only after upgrading. */
class HistoricalSchemaFixture {
  static final String PASSWORD = "Learner@12345";
  private final DataSource source;
  private final JdbcTemplate db;
  private final TransactionTemplate transactions;
  private final PasswordEncoder passwords;

  HistoricalSchemaFixture(DataSource source, JdbcTemplate db, TransactionTemplate transactions, PasswordEncoder passwords) {
    this.source = source;
    this.db = db;
    this.transactions = transactions;
    this.passwords = passwords;
  }

  void upgrade(int baseline, CheckedAction seed, CheckedAction verify) throws Exception {
    String schema = "historical_" + UUID.randomUUID().toString().replace("-", "");
    try {
      flyway(schema, Integer.toString(baseline)).migrate();
      inSchema(schema, seed, false);
      var upgrade = flyway(schema, null);
      upgrade.migrate();
      upgrade.validate();
      assertEquals(0, upgrade.migrate().migrationsExecuted);
      inSchema(schema, verify, true);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  void seedClassroom(String learner, String email, String teacher, String classroom) {
    db.update("INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES (?,?,?,?,'learner','Active')",
        learner, email, "Legacy learner", passwords.encode(PASSWORD));
    db.update("INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES (?,?,?,?,'instructor','Active')",
        teacher, "instructor@algoventure.edu", "Legacy instructor", "unused");
    db.update("INSERT INTO learner_profiles(user_id,display_name) VALUES (?,?)", learner, "Legacy learner");
    db.update("""
        INSERT INTO classrooms(id,instructor_id,name,name_key,description,topic_id,level,invite_code)
        VALUES (?,?,'Legacy class','legacy class','','data-structures','basic','HISTORY1')
        """, classroom, teacher);
    db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", UUID.randomUUID().toString(), classroom, learner);
    db.update("INSERT INTO feature_toggles(id,category,title,description,enabled) VALUES ('leaderboard','Social','Leaderboard','',true)");
  }

  private Flyway flyway(String schema, String version) {
    var config = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema);
    if (version != null) config.target(version);
    return config.load();
  }

  private void inSchema(String schema, CheckedAction action, boolean rollback) throws Exception {
    try {
      transactions.executeWithoutResult(status -> {
        // Verification deliberately includes rejected application transactions, as the original
        // @Transactional tests did. Seed data must commit before Flyway acquires its connection.
        if (rollback) status.setRollbackOnly();
        db.execute("SET LOCAL search_path TO " + schema);
        try { action.run(); }
        catch (Exception failure) { throw new CheckedFailure(failure); }
      });
    } catch (CheckedFailure failure) {
      throw (Exception) failure.getCause();
    }
  }

  @FunctionalInterface interface CheckedAction { void run() throws Exception; }
  private static final class CheckedFailure extends RuntimeException {
    CheckedFailure(Exception cause) { super(cause); }
  }
}
