package edu.algoventure.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import db.migration.V10__Split_tree_traversal;
import db.migration.V14__migrate_user_role_and_status_to_codes;
import db.migration.V9__Retire_combined_stack_queue;
import org.flywaydb.core.api.FlywayException;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;

@SpringBootTest
@ActiveProfiles("test")
class FlywayCompatibilityIntegrationTest {
  private static final String SCRIPT = "V1__portal.sql";
  private static final int LEGACY = -194258262;
  private static final int CANONICAL = 1969684267;
  private static final String OLD_CONSOLIDATION = "V24__consolidate_game_persistence.sql";
  private static final String CONSOLIDATION = "V28__consolidate_game_persistence.sql";
  private static final String CHALLENGE_TIMER = "V29__snapshot_game_challenge_time_limit.sql";
  private static final String CLASSROOM_TOPICS = "V29_1__add_classroom_topic_ids.sql";
  private static final String ALGORITHM_TOPICS = "V30__align_algorithm_topics_and_allow_topic_free_classrooms.sql";
  private static final String REMOVE_CLASSROOM_TOPICS = "V31__drop_classroom_topic_columns.sql";
  private static final String GOOGLE_LINKS = "V32__link_google_accounts.sql";
  private static final String GOOGLE_ONBOARDING = "V33__account_usernames_and_google_onboarding.sql";
  private static final String LEGACY_GOOGLE_LINKS = "V30__link_google_accounts.sql";
  private static final String LEGACY_GOOGLE_ONBOARDING = "V31__account_usernames_and_google_onboarding.sql";
  private static final String ROLE_CHANGE_AUDIT = "V35__add_role_change_audit_details.sql";
  private static final String ASSIGNMENT_ARCHIVE = "V37__archive_assignment_template_drafts.sql";
  private static final String ASSIGNMENT_TITLES = "V38__unique_assignment_template_titles.sql";
  private static final String OIDC = "V26__google_oidc_identities.sql";
  private static final int OIDC_CHECKSUM = 953681239;
  private static final List<String> AUTH_TABLES = List.of("email_registrations",
      "email_registration_rate_limits", "password_reset_otps", "password_reset_rate_limits",
      "google_account_links", "google_oidc_challenges");

  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate db;
  @Autowired FlywayMigrationStrategy strategy;
  @TempDir Path temp;

  @Test
  void v66PreservesLegacyDeadlineDatesAndRestoresTheirWallClockTimes() {
    String schema = newSchema();
    try {
      var config = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history");
      config.target("65").load().migrate();
      db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status)"
          + " VALUES ('teacher','deadlines@example.test','Teacher','fixture-hash',1,0)");
      db.update("INSERT INTO " + schema + ".classrooms(id,instructor_id,name,name_key,description,level,invite_code)"
          + " VALUES ('class','teacher','Class','class','','basic','TZTEST01')");
      db.update("INSERT INTO " + schema + ".assignment_templates(id,instructor_id,title,description)"
          + " VALUES ('template','teacher','Template','')");
      db.update("INSERT INTO " + schema + ".assignments(id,class_id,assignment_template_id,title,description,status,due,due_time)"
          + " VALUES ('assignment','class','template','Assignment','','Active',DATE '2099-12-01',TIME '10:30')");
      db.update("INSERT INTO " + schema + ".quizzes(id,class_id,title,description,status,due,due_time,questions)"
          + " VALUES ('timed','class','Timed','','Published',DATE '2099-12-02',TIME '16:00','[]'),"
          + " ('day','class','Date only','','Published',DATE '2099-12-03',null,'[]')");

      assertThrows(FlywayException.class, () -> config.target("66").load().migrate());
      assertEquals("10:30:00", db.queryForObject("SELECT due_time::text FROM " + schema + ".assignments", String.class));
      assertEquals("16:00:00", db.queryForObject("SELECT due_time::text FROM "
          + schema + ".quizzes WHERE id='timed'", String.class));

      var upgrade = config.placeholders(Map.of("classroomDeadlineLegacyZone", "Asia/Saigon")).load();
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      assertEquals("2099-12-01T18:30:00", db.queryForObject("SELECT due::text || 'T' || due_time::text FROM "
          + schema + ".assignments", String.class));
      assertEquals("2099-12-02T00:00:00", db.queryForObject("SELECT due::text || 'T' || due_time::text FROM "
          + schema + ".quizzes WHERE id='timed'", String.class));
      assertEquals("2099-12-03", db.queryForObject("SELECT due::text FROM "
          + schema + ".quizzes WHERE id='day' AND due_time IS NULL", String.class));
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void v54RetiresUnusedObjectsAndPreservesActivityHistory() {
    String schema = newSchema();
    try {
      var config = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history");
      config.target("53").load().migrate();
      db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status)"
          + " VALUES ('learner','activity@example.test','Learner','fixture-hash',2,0)");
      db.update("INSERT INTO " + schema + ".learner_activity_days"
          + " (user_id,activity_date,first_activity_at,last_activity_at)"
          + " VALUES ('learner', DATE '2026-01-01', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
      var activity = tableRows(schema, List.of("learner_activity_days"));

      var upgrade = config.target("54").load();
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      upgrade.validate();
      assertTrue(db.queryForObject("SELECT to_regprocedure(?) IS NULL AND to_regclass(?) IS NULL",
          Boolean.class, schema + ".snapshot_achievement_rules()", schema + ".idx_learner_activity_days_user_date"));
      assertEquals("PRIMARY KEY (user_id, activity_date)", db.queryForObject(
          "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid=?::regclass AND contype='p'",
          String.class, schema + ".learner_activity_days"));
      assertEquals(activity, tableRows(schema, List.of("learner_activity_days")));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void v55PreservesRuleRevisionsReferencedByHistoricalAwards() {
    String schema = newSchema();
    try {
      var config = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history");
      config.target("54").load().migrate();
      db.update("INSERT INTO " + schema + ".achievement_rule_versions"
          + "(revision,rule_id,name,description,icon,minimum_score,enabled)"
          + " VALUES (7,'legacy','Legacy rule','Historical scoring','first',100,true)");

      assertEquals(1, config.target("55").load().migrate().migrationsExecuted);
      assertTrue(db.queryForObject("SELECT to_regclass(?) IS NULL", Boolean.class,
          schema + ".idx_achievement_rule_versions_latest"));
      assertEquals("Legacy rule", db.queryForObject(
          "SELECT name FROM " + schema + ".achievement_rule_versions WHERE revision=7", String.class));
      assertTrue(db.queryForObject("""
          SELECT EXISTS (
            SELECT 1 FROM pg_constraint fk JOIN pg_constraint pk ON pk.conindid = fk.conindid
            WHERE fk.conrelid = ?::regclass AND fk.contype = 'f'
              AND pk.conrelid = ?::regclass AND pk.contype = 'p')
          """, Boolean.class, schema + ".player_achievements", schema + ".achievement_rule_versions"));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void v56KeepsIndependentCountersForMatchingAuthBuckets() {
    String schema = newSchema();
    try {
      var config = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history");
      config.target("55").load().migrate();
      db.update("INSERT INTO " + schema + ".email_registration_rate_limits VALUES "
          + "('2026-01-01T10:00:00Z','same-key',5), ('2026-01-01T09:00:00Z','same-key',1)");
      db.update("INSERT INTO " + schema + ".password_reset_rate_limits VALUES "
          + "('2026-01-01T10:00:00Z','same-key',3)");

      var upgrade = config.target("56").load();
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      String table = schema + ".auth_rate_limits";
      assertEquals(List.of("password_reset:10:same-key:3", "registration:09:same-key:1", "registration:10:same-key:5"),
          db.queryForList("SELECT flow || ':' || to_char(window_start AT TIME ZONE 'UTC','HH24')"
              + " || ':' || bucket_key || ':' || attempts FROM " + table + " ORDER BY flow, window_start", String.class));
      assertFalse(tableExists(schema, "email_registration_rate_limits"));
      assertFalse(tableExists(schema, "password_reset_rate_limits"));
      assertThrows(DataIntegrityViolationException.class, () -> db.update(
          "INSERT INTO " + table + " VALUES ('registration','2026-01-01T10:00:00Z','same-key',2)"));
      assertThrows(DataIntegrityViolationException.class, () -> db.update(
          "INSERT INTO " + table + " VALUES ('registration',CURRENT_TIMESTAMP,'new-key',0)"));
      assertThrows(DataIntegrityViolationException.class, () -> db.update(
          "INSERT INTO " + table + " VALUES ('invalid',CURRENT_TIMESTAMP,'new-key',1)"));
      upgrade.validate();
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @CsvSource({"false,false,0", "true,false,7", "false,true,0"})
  void v57RetiresOnlyTablesWithoutHistoricalData(boolean hasLink, boolean hasChallenge, int revision) {
    String schema = newSchema();
    try {
      var config = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history");
      config.target("56").load().migrate();
      db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status,google_subject)"
          + " VALUES ('learner','legacy@example.test','Learner','fixture-hash',2,0,'current-subject')");
      if (hasLink) db.update("INSERT INTO " + schema + ".google_account_links VALUES ('historical-subject','learner')");
      if (hasChallenge) db.update("INSERT INTO " + schema + ".google_oidc_challenges"
          + " VALUES ('historical-nonce','GAME',NULL,'2000-01-01T00:00:00Z')");
      db.update("UPDATE " + schema + ".achievement_rule_clock SET revision=?", revision);
      db.update("INSERT INTO " + schema + ".algorithms(id,topic_id,name,difficulty,status,config)"
          + " VALUES ('lesson','sorting','Historical','Easy','Published','{}')");
      db.update("INSERT INTO " + schema + ".accepted_attempts(user_id,client_attempt_id,lesson_id,stage,receipt_recorded,provenance)"
          + " VALUES ('learner','attempt','lesson',1,true,'receipt')");
      db.update("INSERT INTO " + schema + ".achievement_rule_versions(revision,rule_id,name,description,icon,minimum_score,enabled)"
          + " VALUES (7,'legacy','Legacy rule','Historical scoring','first',100,true)");
      db.update("INSERT INTO " + schema + ".player_achievements(user_id,achievement_id,revision,client_attempt_id)"
          + " VALUES ('learner','legacy',7,'attempt')");
      var retainedTables = new ArrayList<>(List.of("app_users", "achievement_rule_versions", "player_achievements"));
      if (hasLink) retainedTables.add("google_account_links");
      if (hasChallenge) retainedTables.add("google_oidc_challenges");
      if (revision != 0) retainedTables.add("achievement_rule_clock");
      var before = tableRows(schema, retainedTables);

      var upgrade = config.target("57").load();
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      assertEquals(hasLink, tableExists(schema, "google_account_links"));
      assertEquals(hasChallenge, tableExists(schema, "google_oidc_challenges"));
      assertEquals(revision != 0, tableExists(schema, "achievement_rule_clock"));
      assertEquals(before, tableRows(schema, retainedTables));
      assertThrows(DataIntegrityViolationException.class, () ->
          db.update("DELETE FROM " + schema + ".achievement_rule_versions WHERE revision=7"));
      upgrade.validate();
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void finalizesAlreadyUploadedAttemptsWithoutChangingExistingReceipts() throws Exception {
    String schema = newSchema();
    try {
      Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("49").load().migrate();
      db.update("INSERT INTO " + schema + ".app_users(id,email,name,password_hash,role,status)"
          + " VALUES ('learner','pending-score@example.test','Learner','fixture-hash',2,0)");
      db.update("INSERT INTO " + schema + ".algorithms(id,topic_id,name,difficulty,status,config)"
          + " VALUES ('insertion','sorting','Insertion','Easy','Published','{}')");
      db.update("INSERT INTO " + schema + ".lesson_scoring_versions"
          + " (lesson_id,formula,points_per_step,penalty_per_error,star_one,star_two,star_three)"
          + " VALUES ('insertion','insertion_moves_v1',80,25,100,200,300)");
      // Fixture inserts use schema-qualified names. The live issue trigger uses the connection's search path.
      db.execute("ALTER TABLE " + schema + ".game_challenges DISABLE TRIGGER snapshot_lesson_result_rules_before_issue");
      for (String attempt : List.of("late", "legacy", "accepted")) {
        db.update("""
            INSERT INTO %s.game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds,issued_at)
            VALUES (?,'learner','insertion','hard',?,60,'2026-01-01T00:00:00Z')
            """.formatted(schema), attempt, """
            {"input":[2,1],"scoring":{"version":1,"formula":"insertion_moves_v1",
             "pointsPerStep":80,"penaltyPerError":25,"starThresholds":[100,200,300]}}
            """);
        db.update("""
            INSERT INTO %s.learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,event_count,client_time_score)
            VALUES ('learner',?,'insertion',?,'2026-01-01T00:00:00Z','completed',5,?)
            """.formatted(schema), attempt, """
            {"serverChallengeId":"%s","source":"map","stage":1,"difficulty":"hard","mode":"play",
             "engineVersion":"gameplay-v1","inputSnapshot":{"input":[2,1]}}
            """.formatted(attempt), attempt.equals("late") ? 999 : null);
        var events = List.of(
            "{\"kind\":\"started\"}",
            "{\"kind\":\"action\",\"action\":\"lift\",\"index\":1}",
            "{\"kind\":\"action\",\"action\":\"shift\",\"index\":0}",
            "{\"kind\":\"action\",\"action\":\"insert\",\"index\":1}",
            attempt.equals("late")
                ? "{\"kind\":\"completed\",\"elapsedMs\":15000,\"clientTimeScore\":999,\"details\":{\"activePlayMs\":15000}}"
                : "{\"kind\":\"completed\"}");
        for (int i = 0; i < events.size(); i++) {
          db.update("""
              INSERT INTO %s.learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,
                                                  occurred_at,raw_event,evaluation,received_at)
              VALUES ('learner',?,?,?,?,'2026-01-01T00:00:00Z',?,'{}',CAST(? AS timestamp with time zone))
              """.formatted(schema), attempt, i + 1, java.util.UUID.randomUUID().toString(),
              i == 0 ? "started" : i == 4 ? "completed" : "action", events.get(i),
              attempt.equals("late") ? "2026-01-01T00:03:00Z" : "2026-01-01T00:00:15Z");
        }
      }
      seedLinearAttemptsBeforeStageScoring(schema);
      db.execute("ALTER TABLE " + schema + ".game_challenges ENABLE TRIGGER snapshot_lesson_result_rules_before_issue");
      db.update("""
          INSERT INTO %s.accepted_attempts(user_id,client_attempt_id,lesson_id,stage,receipt_recorded,provenance)
          VALUES ('learner','accepted','insertion',1,true,'receipt')
          """.formatted(schema));
      var finalizeScores = Flyway.configure().dataSource(dataSource).schemas(schema)
          .table("custom_history").target("50").load();
      assertEquals(1, finalizeScores.migrate().migrationsExecuted);
      assertEquals(750, db.queryForObject("SELECT time_score FROM " + schema
          + ".game_stage_scores WHERE client_attempt_id='late' AND terminal", Integer.class));
      assertEquals(240, db.queryForObject("SELECT (finalized_legacy_score::jsonb->>'score')::int FROM "
          + schema + ".learning_attempts WHERE client_attempt_id='legacy'", Integer.class));
      assertEquals(2, db.queryForObject("SELECT (finalized_legacy_score::jsonb->>'stars')::int FROM "
          + schema + ".learning_attempts WHERE client_attempt_id='legacy'", Integer.class));
      assertEquals(0, db.queryForObject("SELECT count(*) FROM " + schema
          + ".learning_attempts WHERE client_attempt_id='accepted' AND finalized_legacy_score IS NOT NULL", Integer.class));
      assertEquals(750, db.queryForObject("SELECT time_score FROM " + schema
          + ".game_stage_scores WHERE client_attempt_id='linear-ready' AND stage=3 AND terminal", Integer.class));
      assertEquals(2, db.queryForObject("SELECT stars FROM " + schema
          + ".game_stage_scores WHERE client_attempt_id='linear-ready' AND terminal", Integer.class));
      assertEquals(0, db.queryForObject("SELECT count(*) FROM " + schema
          + ".game_stage_scores WHERE client_attempt_id='linear-invalid'", Integer.class));
      assertEquals(0, finalizeScores.migrate().migrationsExecuted);

      var scoreTables = List.of("accepted_attempts", "game_stage_scores", "learning_attempts");
      var originalScores = tableRows(schema, scoreTables);
      var addMapCourses = Flyway.configure().dataSource(dataSource).schemas(schema)
          .table("custom_history").target("51").load();
      assertEquals(1, addMapCourses.migrate().migrationsExecuted);
      assertTrue(tableExists(schema, "game_map_courses"));
      assertEquals(originalScores, tableRows(schema, scoreTables));
      assertEquals(0, addMapCourses.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private void seedLinearAttemptsBeforeStageScoring(String schema) throws Exception {
    db.update("INSERT INTO " + schema + ".algorithms(id,topic_id,name,difficulty,status,config)"
        + " VALUES ('linear','searching','Linear','Easy','Published','{}')");
    var json = new ObjectMapper();
    for (String attempt : List.of("linear-ready", "linear-invalid")) {
      db.update("""
          INSERT INTO %s.game_challenges(id,user_id,lesson_id,difficulty,input_json,time_limit_seconds,issued_at)
          VALUES (?,'learner','linear','hard','{"values":[2,1],"target":2}',60,'2026-01-01T00:00:00Z')
          """.formatted(schema), attempt);
      db.update("""
          INSERT INTO %s.learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,event_count,client_time_score)
          VALUES ('learner',?,'linear',?,'2026-01-01T00:00:00Z','completed',4,999)
          """.formatted(schema), attempt, """
          {"serverChallengeId":"%s","source":"map","stage":1,"difficulty":"hard","mode":"play","engineVersion":"gameplay-v1"}
          """.formatted(attempt));
      var events = List.of(
          json.createObjectNode().put("kind", "started"),
          json.createObjectNode().put("kind", "action").put("action", "scan").put("index", 0),
          json.createObjectNode().put("kind", "action").put("action", "claim")
              .put("index", "linear-ready".equals(attempt) ? 0 : 1),
          json.createObjectNode().put("kind", "completed").put("clientTimeScore", 999));
      events.getLast().putObject("details").put("activePlayMs", 15000);
      for (int i = 0; i < events.size(); i++) {
        var event = events.get(i);
        String eventId = UUID.randomUUID().toString();
        event.put("eventId", eventId).put("sequence", i + 1)
            .put("occurredAt", "2026-01-01T00:00:15Z").put("elapsedMs", i * 5000);
        db.update("""
            INSERT INTO %s.learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,
                                                occurred_at,raw_event,evaluation,received_at)
            VALUES ('learner',?,?,?,?,'2026-01-01T00:00:15Z',?,'{}','2026-01-01T00:03:00Z')
            """.formatted(schema), attempt, i + 1, eventId, event.path("kind").asText(), json.writeValueAsString(event));
      }
    }
  }

  @Test
  void v35PreservesExistingAuditRowsAndLeavesNewFieldsNull() {
    String schema = newSchema();
    try {
      Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("34").load().migrate();
      db.update("INSERT INTO " + schema + ".app_users (id,email,name,password_hash,role,status)"
          + " VALUES ('legacy-actor','legacy-actor@example.test','Admin','fixture-hash',0,0),"
          + " ('legacy-target','legacy-target@example.test','Learner','fixture-hash',2,0)");
      String auditTable = schema + ".audit_events";
      db.update("INSERT INTO " + auditTable + " (id,actor_id,action,target_account_id,changed_fields,created_at)"
          + " VALUES ('legacy-role','legacy-actor','user.role_change','legacy-target','role','2025-01-01T00:00:00Z'),"
          + " ('legacy-log','legacy-actor','user.create','legacy-target',NULL,'2025-01-01T00:01:00Z')");
      var originalAudit = tableRows(schema, List.of("audit_events")).get("audit_events");
      db.update("INSERT INTO " + schema + ".algorithms(id,topic_id,name,difficulty,status,config)"
          + " VALUES ('stack-push','stack','Push','Hard','Published','{}')");

      var assignmentMigration = historyRow(schema, "34");
      var upgrade = latestFlyway(schema);
      int pendingMigrations=upgrade.info().pending().length;
      assertTrue(pendingMigrations>=14);
      assertEquals(pendingMigrations, upgrade.migrate().migrationsExecuted);
      assertEquals("V49__redis_projection_outbox.sql",historyRow(schema,"49").get("script"));
      assertEquals("V48__store_verified_stage_scores.sql",historyRow(schema,"48").get("script"));
      upgrade.validate();
      assertEquals(assignmentMigration, historyRow(schema, "34"));
      assertEquals("V39__add_lesson_scoring_versions.sql", historyRow(schema, "39").get("script"));
      assertEquals("V40__add_lesson_attempt_scores.sql", historyRow(schema, "40").get("script"));
      assertEquals("V44__import_guest_bubble_progress.sql", historyRow(schema, "44").get("script"));
      assertEquals("Easy", db.queryForObject("SELECT difficulty FROM " + schema
          + ".algorithms WHERE id='stack-push'", String.class));

      assertEquals(ROLE_CHANGE_AUDIT, historyRow(schema, "35").get("script"));
      assertEquals("V36__bubble_next_actions.sql", historyRow(schema, "36").get("script"));
      assertEquals(originalAudit, auditRowsWithoutRoleChangeFields(schema));
      assertEquals(2, db.queryForObject("SELECT count(*) FROM " + auditTable
          + " WHERE previous_role IS NULL AND requested_role IS NULL AND source IS NULL AND outcome IS NULL",
          Integer.class));
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void alignsAlreadyAppliedAssignmentMigrationsAndBackfillsBubbleActions(boolean uniqueTitlesApplied) throws Exception {
    String schema = newSchema();
    try {
      Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("35").load().migrate();
      var legacy = Files.createDirectory(temp.resolve("legacy-assignments"));
      Files.writeString(legacy.resolve("V36__archive_assignment_template_drafts.sql"),
          new ClassPathResource("db/migration/" + ASSIGNMENT_ARCHIVE).getContentAsString(StandardCharsets.UTF_8));
      if (uniqueTitlesApplied) {
        Files.writeString(legacy.resolve("V37__unique_assignment_template_titles.sql"),
            new ClassPathResource("db/migration/" + ASSIGNMENT_TITLES).getContentAsString(StandardCharsets.UTF_8));
      }
      Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history")
          .locations("filesystem:" + legacy.toAbsolutePath()).ignoreMigrationPatterns("*:missing").load().migrate();
      var oldArchive = historyRow(schema, "36");
      var oldTitles = uniqueTitlesApplied ? historyRow(schema, "37") : null;

      var upgrade = latestFlyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      assertEquals("V36__bubble_next_actions.sql", historyRow(schema, "36").get("script"));
      assertEquals(ASSIGNMENT_ARCHIVE, historyRow(schema, "37").get("script"));
      assertEquals(oldArchive.get("installed_rank"), historyRow(schema, "37").get("installed_rank"));
      assertEquals(ASSIGNMENT_TITLES, historyRow(schema, "38").get("script"));
      if (oldTitles != null) assertEquals(oldTitles.get("installed_rank"), historyRow(schema, "38").get("installed_rank"));
      strategy.migrate(upgrade);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void upgradesBothV1HistoriesAndKeepsExistingData(boolean legacy) throws Exception {
    String schema = newSchema();
    try {
      var initial = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("1");
      if (legacy) {
        // Recreate exactly the shipped V1 from 8f0f539 in a temporary migration location.
        String sql = new ClassPathResource("db/migration/" + SCRIPT).getContentAsString(StandardCharsets.UTF_8);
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

      var upgrade = latestFlyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      assertEquals(CANONICAL, checksum(schema, "1"));
      assertEquals(ROLE_CHANGE_AUDIT, historyRow(schema, "35").get("script"));
      assertEquals("retained-hash", db.queryForObject("SELECT password_hash FROM " + schema
          + ".app_users WHERE id='existing-admin'", String.class));
      assertEquals("existing-admin", db.queryForObject("SELECT instructor_id FROM " + schema
          + ".classrooms WHERE id='existing-class'", String.class));
      assertNoClassroomTopicColumns(schema);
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

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void upgradesHistoricalConsolidationAndResumesAfterHistoryRemapWithoutChangingData(
      boolean historyAlreadyRemapped) throws Exception {
    String schema = newSchema();
    try {
      historicalConsolidation(schema);
      var beforeData = tableRows(schema);
      beforeData.put("algorithms", algorithmRowsWithoutTopic(schema));
      beforeData.put("classrooms", classroomRowsWithoutTopics(schema));
      beforeData.put("app_users", accountRowsWithoutGoogleFields(schema));
      var beforeHistory = historyRow(schema, "24");
      assertFalse(tableExists(schema, "email_registrations"));
      if (historyAlreadyRemapped) {
        // Reproduce interruption after the narrowly scoped history update, before auth migrations.
        db.update("UPDATE " + schema + ".custom_history SET version='28',script=? WHERE version='24'",
            CONSOLIDATION);
      }

      var v30 = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("30").load();
      strategy.migrate(v30);
      assertEquals("{sorting}", db.queryForObject("SELECT topic_ids::text FROM " + schema
          + ".classrooms WHERE id='class'", String.class));
      var beforeV31 = tableRows(schema);
      beforeV31.put("classrooms", classroomRowsWithoutTopics(schema));
      beforeV31.put("app_users", accountRowsWithoutGoogleFields(schema));

      var upgrade = flyway(schema);
      assertEquals(3, upgrade.migrate().migrationsExecuted);
      upgrade.validate();
      assertNoClassroomTopicColumns(schema);
      var afterV31 = tableRows(schema, beforeV31.keySet());
      afterV31.put("app_users", accountRowsWithoutGoogleFields(schema));
      assertEquals(beforeV31, afterV31);

      var expectedHistory = new LinkedHashMap<>(beforeHistory);
      expectedHistory.put("version", "28");
      expectedHistory.put("script", CONSOLIDATION);
      assertEquals(expectedHistory, historyRow(schema, "28"));
      assertEquals("V24__registration_email_verification.sql", historyRow(schema, "24").get("script"));
      var afterData = tableRows(schema, beforeData.keySet());
      afterData.put("algorithms", algorithmRowsWithoutTopic(schema));
      afterData.put("game_challenges", gameChallengeRowsWithoutTimer(schema));
      afterData.put("app_users", accountRowsWithoutGoogleFields(schema));
      assertEquals(beforeData, afterData);
      assertEquals(CHALLENGE_TIMER, historyRow(schema, "29").get("script"));
      assertEquals(CLASSROOM_TOPICS, historyRow(schema, "29.1").get("script"));
      assertEquals(ALGORITHM_TOPICS, historyRow(schema, "30").get("script"));
      assertEquals(REMOVE_CLASSROOM_TOPICS, historyRow(schema, "31").get("script"));
      assertEquals(List.of("array"), db.queryForList("SELECT DISTINCT topic_id FROM " + schema + ".algorithms", String.class));
      assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM " + schema
          + ".game_challenges WHERE time_limit_seconds IS NOT NULL", Integer.class));
      for (String table : AUTH_TABLES) assertTrue(tableExists(schema, table), table);
      assertEquals(29, tableRows(schema).size());
      assertEquals("data:image/png;base64,original-image-evidence", db.queryForObject(
          "SELECT avatar_image FROM " + schema + ".app_users WHERE id='u1'", String.class));
      assertEquals(1000000901L, db.queryForObject(
          "SELECT nextval('" + schema + ".app_users_game_id_seq')", Long.class));

      var completeHistory = allHistory(schema);
      strategy.migrate(upgrade);
      assertEquals(completeHistory, allHistory(schema));
      var rerunData = tableRows(schema, beforeData.keySet());
      rerunData.put("algorithms", algorithmRowsWithoutTopic(schema));
      rerunData.put("game_challenges", gameChallengeRowsWithoutTimer(schema));
      rerunData.put("app_users", accountRowsWithoutGoogleFields(schema));
      assertEquals(beforeData, rerunData);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"29", "30", "31"})
  void remapsLocalClassroomV29AndAppliesSharedTimerMigration(String target) throws Exception {
    String schema = newSchema();
    try {
      Path oldSql = copyMigrationSql(false, true);
      for (String name : List.of(CONSOLIDATION, ALGORITHM_TOPICS,
          REMOVE_CLASSROOM_TOPICS)) {
        try (var input = new ClassPathResource("db/migration/" + name).getInputStream()) {
          Files.copy(input, oldSql.resolve(name));
        }
      }
      try (var input = new ClassPathResource("db/migration/" + CLASSROOM_TOPICS).getInputStream()) {
        Files.copy(input, oldSql.resolve("V29__add_classroom_topic_ids.sql"));
      }
      historicalFlyway(schema, oldSql, "23").migrate();
      seedConsolidationFixture(schema);
      historicalFlyway(schema, oldSql, target).migrate();
      var priorTopics = new LinkedHashMap<>(historyRow(schema, "29"));
      var priorAssignments = tableRows(schema, List.of("assignments", "assignment_lessons"));
      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      priorTopics.put("version", "29.1");
      priorTopics.put("script", CLASSROOM_TOPICS);
      assertEquals(priorTopics, historyRow(schema, "29.1"));
      assertEquals(OIDC, historyRow(schema, "26").get("script"));
      assertEquals(OIDC_CHECKSUM, checksum(schema, "26"));
      assertEquals(CHALLENGE_TIMER, historyRow(schema, "29").get("script"));
      assertEquals(0, db.queryForObject("SELECT count(*) FROM " + schema + ".game_challenges WHERE time_limit_seconds IS NOT NULL", Integer.class));
      assertEquals(priorAssignments, tableRows(schema, priorAssignments.keySet()));
      assertNoClassroomTopicColumns(schema);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void preservesAlreadyAppliedRegistrationHistoryWhileConsolidating() throws Exception {
    String schema = newSchema();
    try {
      var prior = Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history")
          .target("24").load();
      prior.migrate();
      seedConsolidationFixture(schema);
      db.update("INSERT INTO " + schema + ".email_registrations "
          + "(id,email,otp_mac,link_hash,issued_at,expires_at,failed_attempts) "
          + "VALUES (?::uuid,'retained@example.test','retained-otp','retained-link',"
          + "'2021-01-01T01:02:03Z','2021-01-01T01:17:03Z',2)", UUID.randomUUID().toString());
      var registration = historyRow(schema, "24");
      var registrations = tableRows(schema, List.of("email_registrations"));

      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      assertEquals(registration, historyRow(schema, "24"));
      assertEquals(registrations, tableRows(schema, List.of("email_registrations")));
      assertEquals("retained-hash-one", db.queryForObject(
          "SELECT password_hash FROM " + schema + ".app_users WHERE id='u1'", String.class));
      assertTrue(tableExists(schema, "completion_records"));
      assertEquals(CONSOLIDATION, historyRow(schema, "28").get("script"));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void preservesExistingPasswordResetTokensAndDefaultsThemToNonOtpGrants() throws Exception {
    String schema = newSchema();
    try {
      historicalConsolidation(schema);
      db.update("INSERT INTO " + schema + ".password_reset_tokens "
          + "(id,user_id,token_hash,account_version,created_at,expires_at,used_at) VALUES "
          + "(?::uuid,'u1','original-unused-token-hash',7,'2026-01-01T01:02:03.123456Z',"
          + "'2099-01-01T01:32:03.123456Z',NULL),"
          + "(?::uuid,'u2','original-used-token-hash',9,'2021-01-01T01:02:03.123456Z',"
          + "'2021-01-01T01:32:03.123456Z','2021-01-01T01:12:03.123456Z')",
          UUID.randomUUID().toString(), UUID.randomUUID().toString());
      var originalTokens = db.queryForList("SELECT to_jsonb(entry)::text FROM " + schema
          + ".password_reset_tokens entry ORDER BY id", String.class);

      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();

      assertEquals(originalTokens, db.queryForList("SELECT (to_jsonb(entry)-'otp_grant')::text FROM "
          + schema + ".password_reset_tokens entry ORDER BY id", String.class));
      assertEquals(2, db.queryForObject("SELECT count(*) FROM " + schema
          + ".password_reset_tokens WHERE otp_grant=false", Integer.class));
      // An insert that omits the new column must retain the historical link-token semantics.
      db.update("INSERT INTO " + schema + ".password_reset_tokens "
          + "(id,user_id,token_hash,account_version,created_at,expires_at) VALUES "
          + "(?::uuid,'u1','new-link-token-hash',7,'2026-01-01T02:00:00Z','2099-01-01T02:30:00Z')",
          UUID.randomUUID().toString());
      assertEquals(Boolean.FALSE, db.queryForObject("SELECT otp_grant FROM " + schema
          + ".password_reset_tokens WHERE token_hash='new-link-token-hash'", Boolean.class));
      assertThrows(DataIntegrityViolationException.class, () -> db.update("INSERT INTO " + schema
          + ".password_reset_tokens (id,user_id,token_hash,account_version,created_at,expires_at,otp_grant) "
          + "VALUES (?::uuid,'u1','invalid-null-grant',7,'2026-01-01T02:00:00Z','2099-01-01T02:30:00Z',NULL)",
          UUID.randomUUID().toString()));
      assertEquals(3, db.queryForObject("SELECT count(*) FROM " + schema
          + ".password_reset_tokens", Integer.class));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void upgradesPasswordResetHistoryThatPredatesRegistration() throws Exception {
    String schema = newSchema();
    try {
      Path priorSql = copyMigrationSql(false, false);
      historicalFlyway(schema, priorSql, "27").migrate();
      seedConsolidationFixture(schema);
      var otpHistory = historyRow(schema, "25");
      var rateHistory = historyRow(schema, "27");
      assertFalse(tableExists(schema, "email_registrations"));

      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      assertEquals(otpHistory, historyRow(schema, "25"));
      assertEquals(rateHistory, historyRow(schema, "27"));
      assertEquals("V24__registration_email_verification.sql", historyRow(schema, "24").get("script"));
      assertEquals(CONSOLIDATION, historyRow(schema, "28").get("script"));
      for (String table : AUTH_TABLES) assertTrue(tableExists(schema, table), table);
      assertEquals("retained-hash-one", db.queryForObject(
          "SELECT password_hash FROM " + schema + ".app_users WHERE id='u1'", String.class));
      assertEquals(0, upgrade.migrate().migrationsExecuted);
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"26", "27", "28", "29", "31"})
  void preservesKnownHistoryWhenResolvingV26(String previousVersion) throws Exception {
    String schema = newSchema();
    try {
      var prior = previousVersion.equals("26")
          ? Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("26").load()
          : historicalFlyway(schema, preOidcSql(), previousVersion);
      prior.migrate();
      db.update("INSERT INTO " + schema + ".app_users (id,email,name,password_hash,role,status)"
          + " VALUES ('retained-learner','retained@example.test','Learner','fixture-hash',2,0)");
      if (previousVersion.equals("26")) {
        db.update("INSERT INTO " + schema + ".google_account_links (google_subject,user_id)"
            + " VALUES ('fixture-subject','retained-learner')");
        db.update("INSERT INTO " + schema + ".google_oidc_challenges (nonce_hash,client_type,expires_at)"
            + " VALUES ('fixture-nonce','GAME','2099-01-01T00:00:00Z')");
      }
      var priorHistory = allHistory(schema);
      var googleTables = List.of("google_account_links", "google_oidc_challenges");
      var googleData = previousVersion.equals("26") ? tableRows(schema, googleTables) : null;
      if (!previousVersion.equals("26")) {
        assertFalse(tableExists(schema, "google_account_links"));
        assertFalse(tableExists(schema, "google_oidc_challenges"));
      }
      var priorData = switch (previousVersion) {
        case "28", "29", "31" -> dataUnaffectedByMigrationsAfterV28(schema);
        default -> null;
      };

      var upgrade = flyway(schema);
      strategy.migrate(upgrade);
      upgrade.validate();
      var upgradedHistory = allHistory(schema);
      assertEquals(priorHistory, upgradedHistory.subList(0, priorHistory.size()));
      var applied = upgradedHistory.subList(priorHistory.size(), upgradedHistory.size()).stream()
          .map(row -> row.get("version")).toList();
      assertEquals(switch (previousVersion) {
        case "26" -> List.of("27", "28", "29", "29.1", "30", "31", "32", "33");
        case "27" -> List.of("26", "28", "29", "29.1", "30", "31", "32", "33");
        case "28" -> List.of("26", "29", "29.1", "30", "31", "32", "33");
        case "29" -> List.of("26", "29.1", "30", "31", "32", "33");
        case "31" -> List.of("26", "32", "33");
        default -> throw new AssertionError(previousVersion);
      }, applied);
      assertEquals(OIDC, historyRow(schema, "26").get("script"));
      assertEquals(OIDC_CHECKSUM, checksum(schema, "26"));
      assertNoClassroomTopicColumns(schema);
      if (googleData != null) assertEquals(googleData, tableRows(schema, googleTables));
      if (priorData != null) assertEquals(priorData, dataUnaffectedByMigrationsAfterV28(schema));
      assertEquals("fixture-hash", db.queryForObject("SELECT password_hash FROM " + schema
          + ".app_users WHERE id='retained-learner'", String.class));
      strategy.migrate(upgrade);
      assertEquals(upgradedHistory, allHistory(schema));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"old-versions", "remapped", "unknown-checksum", "duplicate-destination"})
  void reconcilesLegacyGoogleHistoryAndPreservesLinkedAccounts(String scenario) throws Exception {
    String schema = newSchema();
    try {
      var directory = preOidcSql();
      for (String script : List.of(CLASSROOM_TOPICS, ALGORITHM_TOPICS, REMOVE_CLASSROOM_TOPICS)) {
        Files.delete(directory.resolve(script));
      }
      try (var links = new ClassPathResource("db/migration/" + GOOGLE_LINKS).getInputStream();
           var onboarding = new ClassPathResource("db/migration/" + GOOGLE_ONBOARDING).getInputStream()) {
        Files.copy(links, directory.resolve(LEGACY_GOOGLE_LINKS));
        Files.copy(onboarding, directory.resolve(LEGACY_GOOGLE_ONBOARDING));
      }
      historicalFlyway(schema, directory, "31").migrate();
      db.update("INSERT INTO " + schema + ".app_users (id,email,name,password_hash,role,status,google_subject,username)"
          + " VALUES ('linked','linked@example.test','Learner','fixture-hash',2,0,'google-subject','linked-user')");
      db.update("INSERT INTO " + schema + ".google_onboarding_grants (token_hash,google_subject,email,portal,expires_at)"
          + " VALUES (repeat('a',64),'onboarding-subject','onboarding@example.test',true,'2099-01-01T00:00:00Z')");
      db.update("INSERT INTO " + schema
          + ".classrooms (id,instructor_id,name,name_key,description,topic_id,level,invite_code)"
          + " VALUES ('class','linked','Existing Classroom','existing classroom','','sorting','basic','TESTCODE')");
      var links = new LinkedHashMap<>(historyRow(schema, "30"));
      var onboarding = new LinkedHashMap<>(historyRow(schema, "31"));
      links.put("version", "32");
      links.put("script", GOOGLE_LINKS);
      onboarding.put("version", "33");
      onboarding.put("script", GOOGLE_ONBOARDING);

      if (scenario.equals("remapped")) {
        db.update("UPDATE " + schema + ".custom_history SET version='32',script=? WHERE version='30'", GOOGLE_LINKS);
        db.update("UPDATE " + schema + ".custom_history SET version='33',script=? WHERE version='31'", GOOGLE_ONBOARDING);
      } else if (scenario.equals("unknown-checksum")) {
        db.update("UPDATE " + schema + ".custom_history SET checksum=42 WHERE version='31'");
      } else if (scenario.equals("duplicate-destination")) {
        db.update("INSERT INTO " + schema + ".custom_history"
            + " (installed_rank,version,description,type,script,checksum,installed_by,execution_time,success)"
            + " SELECT installed_rank+1,'33',description,type,?,checksum,installed_by,execution_time,success FROM "
            + schema + ".custom_history WHERE version='31'", GOOGLE_ONBOARDING);
      }

      var upgrade = flyway(schema);
      var originalAccounts = tableRows(schema, List.of("app_users", "google_onboarding_grants"));
      var originalClasses = classroomRowsWithoutTopics(schema);
      if (scenario.equals("unknown-checksum") || scenario.equals("duplicate-destination")) {
        var beforeHistory = allHistory(schema);
        assertThrows(IllegalStateException.class, () -> strategy.migrate(upgrade));
        assertEquals(beforeHistory, allHistory(schema));
      } else {
        strategy.migrate(upgrade);
        upgrade.validate();
        assertEquals(links, historyRow(schema, "32"));
        assertEquals(onboarding, historyRow(schema, "33"));
        assertEquals(CLASSROOM_TOPICS, historyRow(schema, "29.1").get("script"));
        assertEquals(ALGORITHM_TOPICS, historyRow(schema, "30").get("script"));
        assertEquals(REMOVE_CLASSROOM_TOPICS, historyRow(schema, "31").get("script"));
        assertEquals(OIDC, historyRow(schema, "26").get("script"));
        assertNoClassroomTopicColumns(schema);
        assertEquals(0, upgrade.migrate().migrationsExecuted);
      }
      assertEquals(originalAccounts, tableRows(schema, originalAccounts.keySet()));
      assertEquals(originalClasses, classroomRowsWithoutTopics(schema));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"v25-checksum", "v27-checksum", "v28-checksum", "v26-checksum", "unknown-gap", "existing-google-table"})
  void rejectsUnverifiedV26BackfillWithoutChangingHistoryOrData(String problem) throws Exception {
    String schema = newSchema();
    try {
      var directory = preOidcSql();
      var previousVersion = problem.equals("v25-checksum") || problem.equals("v27-checksum") ? "27" : "28";
      historicalFlyway(schema, directory, previousVersion).migrate();
      var upgrade = flyway(schema);
      switch (problem) {
        case "v25-checksum", "v27-checksum", "v28-checksum" ->
            db.update("UPDATE " + schema + ".custom_history SET checksum=42 WHERE version=?", problem.substring(1, 3));
        case "v26-checksum", "unknown-gap" -> {
          String sql = new ClassPathResource("db/migration/" + OIDC).getContentAsString(StandardCharsets.UTF_8);
          Files.writeString(directory.resolve(OIDC), problem.equals("v26-checksum") ? sql + "\n-- changed checksum\n" : sql);
          if (problem.equals("unknown-gap")) {
            Files.writeString(directory.resolve("V26_1__unexpected.sql"), "CREATE TABLE unexpected (id INTEGER);");
          }
          upgrade = historicalFlyway(schema, directory, "latest");
        }
        case "existing-google-table" -> db.execute("CREATE TABLE " + schema + ".google_oidc_challenges (id INTEGER)");
        default -> throw new AssertionError(problem);
      }
      var beforeHistory = allHistory(schema);
      var beforeData = tableRows(schema);
      var candidate = upgrade;
      assertThrows(FlywayException.class, () -> strategy.migrate(candidate));
      assertEquals(beforeHistory, allHistory(schema));
      assertEquals(beforeData, tableRows(schema));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private Path preOidcSql() throws Exception {
    Path directory = copyMigrationSql(false, true);
    for (String script : List.of(CONSOLIDATION, CHALLENGE_TIMER, CLASSROOM_TOPICS,
        ALGORITHM_TOPICS, REMOVE_CLASSROOM_TOPICS)) {
      try (var input = new ClassPathResource("db/migration/" + script).getInputStream()) {
        Files.copy(input, directory.resolve(script));
      }
    }
    return directory;
  }

  private Map<String, List<String>> dataUnaffectedByMigrationsAfterV28(String schema) {
    var rows = tableRows(schema);
    rows.remove("google_account_links");
    rows.remove("google_oidc_challenges");
    rows.remove("google_onboarding_grants");
    rows.put("app_users", accountRowsWithoutGoogleFields(schema));
    rows.put("algorithms", algorithmRowsWithoutTopic(schema));
    rows.put("classrooms", classroomRowsWithoutTopics(schema));
    rows.put("game_challenges", gameChallengeRowsWithoutTimer(schema));
    return rows;
  }

  @ParameterizedTest
  @ValueSource(strings = {"checksum", "script", "type", "failed", "existing28"})
  void refusesUnknownOrConflictingConsolidationHistoryWithoutRewritingIt(String problem) throws Exception {
    String schema = newSchema();
    try {
      historicalConsolidation(schema);
      switch (problem) {
        case "checksum" -> db.update("UPDATE " + schema + ".custom_history SET checksum=42 WHERE version='24'");
        case "script" -> db.update("UPDATE " + schema
            + ".custom_history SET script='V24__unknown_consolidation.sql' WHERE version='24'");
        case "type" -> db.update("UPDATE " + schema + ".custom_history SET type='JDBC' WHERE version='24'");
        case "failed" -> db.update("UPDATE " + schema + ".custom_history SET success=false WHERE version='24'");
        case "existing28" -> db.update("INSERT INTO " + schema + ".custom_history "
            + "(installed_rank,version,description,type,script,checksum,installed_by,installed_on,execution_time,success) "
            + "SELECT installed_rank+1,'28',description,type,?,checksum,installed_by,installed_on,execution_time,success "
            + "FROM " + schema + ".custom_history WHERE version='24'", CONSOLIDATION);
        default -> throw new AssertionError(problem);
      }
      var beforeHistory = allHistory(schema);
      var beforeData = tableRows(schema);

      assertThrows(RuntimeException.class, () -> strategy.migrate(flyway(schema)));

      assertEquals(beforeHistory, allHistory(schema));
      assertEquals(beforeData, tableRows(schema));
      assertFalse(tableExists(schema, "email_registrations"));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test
  void refusesToRemapWhenResolvedConsolidationHasChanged() throws Exception {
    String schema = newSchema();
    try {
      historicalConsolidation(schema);
      var beforeHistory = allHistory(schema);
      var beforeData = tableRows(schema);
      Path changedSql = copyMigrationSql(false, true);
      Files.writeString(changedSql.resolve(CONSOLIDATION),
          new ClassPathResource("db/migration/" + CONSOLIDATION)
              .getContentAsString(StandardCharsets.UTF_8) + "\n-- unexpected alteration\n");
      var changed = historicalFlyway(schema, changedSql, "latest");

      assertThrows(RuntimeException.class, () -> strategy.migrate(changed));

      assertEquals(beforeHistory, allHistory(schema));
      assertEquals(beforeData, tableRows(schema));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private void historicalConsolidation(String schema) throws Exception {
    Path priorSql = copyMigrationSql(true, false);
    historicalFlyway(schema, priorSql, "23").migrate();
    seedConsolidationFixture(schema);
    historicalFlyway(schema, priorSql, "24").migrate();
    assertEquals(OLD_CONSOLIDATION, historyRow(schema, "24").get("script"));
  }

  private Path copyMigrationSql(boolean oldConsolidation, boolean includeRegistration) throws Exception {
    Path directory = Files.createDirectory(temp.resolve("sql-" + UUID.randomUUID()));
    for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/V*.sql")) {
      String name = resource.getFilename();
      String versionText = name.substring(1, name.indexOf("__"));
      if (versionText.contains("_")) continue;
      int version = Integer.parseInt(versionText);
      if (version <= 23 || (!oldConsolidation && (version == 25 || version == 27
          || includeRegistration && version == 24))) {
        try (var input = resource.getInputStream()) { Files.copy(input, directory.resolve(name)); }
      }
    }
    if (oldConsolidation) {
      try (var input = new ClassPathResource("db/migration/" + CONSOLIDATION).getInputStream()) {
        Files.copy(input, directory.resolve(OLD_CONSOLIDATION));
      }
    }
    return directory;
  }

  private Flyway historicalFlyway(String schema, Path directory, String target) {
    return Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).table("custom_history")
        .locations("filesystem:" + directory.toAbsolutePath()).target(target)
        .javaMigrations(new V9__Retire_combined_stack_queue(),
            new V10__Split_tree_traversal(),
            new V14__migrate_user_role_and_status_to_codes()).load();
  }

  private void seedConsolidationFixture(String schema) throws Exception {
    try (var connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try (var path = connection.prepareStatement("SELECT set_config('search_path', ?, true)")) {
        path.setString(1, schema);
        path.execute();
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("fixtures/consolidation-v23.sql"));
        connection.commit();
      } catch (Exception error) {
        connection.rollback();
        throw error;
      }
    }
  }

  private Map<String, Object> historyRow(String schema, String version) {
    return db.queryForMap("SELECT * FROM " + schema + ".custom_history WHERE version=?", version);
  }

  private List<Map<String, Object>> allHistory(String schema) {
    return db.queryForList("SELECT * FROM " + schema + ".custom_history ORDER BY installed_rank");
  }

  private boolean tableExists(String schema, String table) {
    return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM information_schema.tables "
        + "WHERE table_schema=? AND table_name=?)", Boolean.class, schema, table));
  }

  private Map<String, List<String>> tableRows(String schema) {
    return tableRows(schema, db.queryForList("SELECT table_name FROM information_schema.tables "
        + "WHERE table_schema=? AND table_type='BASE TABLE' AND table_name <> 'custom_history' ORDER BY table_name",
        String.class, schema));
  }

  private List<String> auditRowsWithoutRoleChangeFields(String schema) {
    return db.queryForList("SELECT (to_jsonb(entry) - 'previous_role' - 'requested_role' - 'source' - 'outcome')::text FROM "
        + schema + ".audit_events entry ORDER BY 1", String.class);
  }

  private List<String> algorithmRowsWithoutTopic(String schema) {
    return db.queryForList("SELECT (to_jsonb(entry) - 'topic_id')::text FROM " + schema
        + ".algorithms entry ORDER BY 1", String.class);
  }

  private List<String> gameChallengeRowsWithoutTimer(String schema) {
    return db.queryForList("SELECT (to_jsonb(entry) - 'time_limit_seconds')::text FROM " + schema
        + ".game_challenges entry ORDER BY 1", String.class);
  }

  private List<String> classroomRowsWithoutTopics(String schema) {
    return db.queryForList("SELECT (to_jsonb(entry) - 'topic_id' - 'topic_ids')::text FROM " + schema
        + ".classrooms entry ORDER BY 1", String.class);
  }

  private List<String> accountRowsWithoutGoogleFields(String schema) {
    return db.queryForList("SELECT (to_jsonb(entry) - 'google_subject' - 'username')::text FROM " + schema
        + ".app_users entry ORDER BY 1", String.class);
  }

  private void assertNoClassroomTopicColumns(String schema) {
    assertEquals(List.of(), db.queryForList("SELECT column_name FROM information_schema.columns "
        + "WHERE table_schema=? AND table_name='classrooms' AND column_name IN ('topic_id', 'topic_ids')",
        String.class, schema));
  }

  private Map<String, List<String>> tableRows(String schema, Iterable<String> tables) {
    var rows = new LinkedHashMap<String, List<String>>();
    for (String table : tables) {
      rows.put(table, db.queryForList("SELECT to_jsonb(entry)::text FROM " + schema + "." + table
          + " entry ORDER BY 1", String.class));
    }
    return rows;
  }

  private Flyway latestFlyway(String schema) {
    return Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").load();
  }

  private Flyway flyway(String schema) {
    return Flyway.configure().dataSource(dataSource).schemas(schema).table("custom_history").target("33").load();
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
