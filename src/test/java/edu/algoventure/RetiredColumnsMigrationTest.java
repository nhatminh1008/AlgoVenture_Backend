package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Uses only a random owned schema in the explicitly configured test database. */
class RetiredColumnsMigrationTest {
  private DataSource source;
  private Connection connection;
  private JdbcTemplate db;
  private String schema;

  @BeforeEach void populatedV72() throws Exception {
    String url = System.getenv("CONSOLIDATION_TEST_DB_URL");
    if (url == null || url.isBlank()) url = System.getenv("TEST_DB_URL");
    assertTrue(url != null && !url.isBlank(),
        "Set CONSOLIDATION_TEST_DB_URL or TEST_DB_URL to the dedicated PostgreSQL test database");
    source = new DriverManagerDataSource(url, System.getenv().getOrDefault("TEST_DB_USER", "postgres"),
        System.getenv().getOrDefault("TEST_DB_PASSWORD", ""));
    schema = "retired_columns_" + UUID.randomUUID().toString().replace("-", "");
    flyway("72").migrate();
    connection = source.getConnection();
    connection.setSchema(schema);
    db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    db.update("""
        INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES
          ('teacher','teacher@example.test','Teacher','fixture-hash',1,0),
          ('learner','learner@example.test','Learner','fixture-hash',2,0)
        """);
    db.update("""
        INSERT INTO classrooms(id,instructor_id,name,name_key,description,level,invite_code) VALUES
          ('room','teacher','Original class','original-class','Keep this description','basic','OLD12345'),
          ('other','teacher','Other class','other-class','','basic',NULL)
        """);
    db.update("""
        INSERT INTO classroom_join_codes(code,classroom_id,issued_at,expires_at) VALUES
          ('OLD12345','room',NULL,'1970-01-01T00:00:00Z'),
          ('ACT12345','room','2026-12-04T00:00:00Z','2099-12-04T00:10:00Z')
        """);
    db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES ('member','room','learner')");
    db.update("""
        INSERT INTO algorithms(id,topic_id,name,difficulty,status,config)
        VALUES ('bubble','sorting','Bubble','Easy','Published','{"timeLimit":120}')
        """);
    db.update("""
        INSERT INTO game_challenges(id,user_id,lesson_id,difficulty,input_json,issued_at,
                                    time_limit_seconds,achievement_revision,map_exercise_id) VALUES
          ('challenge-zero','learner','bubble','easy','[2,1]','2026-12-03T17:00:00Z',120,0,'bubble-1'),
          ('challenge-null','learner','bubble','easy','[3,1,2]','2026-12-03T17:01:00Z',120,NULL,'bubble-2')
        """);
    db.update("""
        INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,
                                      event_count,bubble_next_action_json)
        VALUES ('learner','challenge-zero','bubble','{"source":"preserved telemetry"}',
                '2026-12-03T17:00:00Z','in_progress',2,'{"action":"compare","indices":[0,1]}')
        """);
    db.update("""
        INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,
                                          occurred_at,raw_event,evaluation,received_at) VALUES
          ('learner','challenge-zero',1,'event-visible','action','2026-12-03T17:00:01Z',
           '{"payload":"keep original action"}','{"correct":true}','2026-12-03T17:00:02Z'),
          ('learner','challenge-zero',2,'event-private','private_metadata','2026-12-03T17:00:03Z',
           '{"payload":"keep filtered event too"}','not JSON','2026-12-03T17:00:04Z')
        """);
    db.update("INSERT INTO gameplay_log_player_codes(user_id,player_code) VALUES ('learner',repeat('a',64))");
    db.update("""
        INSERT INTO adaptive_recommendations(id,user_id,client_request_id,context_json,response_json)
        VALUES ('recommendation','learner','request','{"history":[1,2]}','{"lesson":"bubble"}')
        """);
  }

  @AfterEach void removeOnlyOwnedSchema() throws Exception {
    if (connection != null) connection.close();
    if (source != null && schema != null && schema.matches("retired_columns_[0-9a-f]{32}"))
      new JdbcTemplate(source).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
  }

  @Test void dropsOnlyRetiredColumnsAndPreservesEveryOtherRowAndInteractionView() {
    var before = snapshot(true);
    var viewBefore = viewDefinition();
    var logBefore = rows("admin_interaction_log", false);
    assertEquals(41, before.size());
    assertEquals(42, tableCount());
    assertEquals(2, retiredColumnCount());
    assertTrue(legacyIndexExists());
    assertEquals(1, db.queryForObject("SELECT count(*) FROM admin_interaction_log", Integer.class));
    assertEquals("2026-12-04", db.queryForObject("SELECT event_day::text FROM admin_interaction_log", String.class));

    assertEquals(1, flyway("73").migrate().migrationsExecuted);
    assertEquals(before, snapshot(true));
    assertEquals(viewBefore, viewDefinition());
    assertEquals(logBefore, rows("admin_interaction_log", false));
    assertEquals(42, tableCount());
    assertEquals(0, retiredColumnCount());
    assertFalse(legacyIndexExists());
    flyway("73").validate();
    assertEquals(0, flyway("73").migrate().migrationsExecuted);
    assertEquals(before, snapshot(true));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "DELETE FROM classroom_join_codes WHERE code='OLD12345'",
      "UPDATE classroom_join_codes SET classroom_id='other' WHERE code='OLD12345'",
      "UPDATE game_challenges SET achievement_revision=7 WHERE id='challenge-zero'"
  })
  void refusesUnpreservedHistoryWithoutChangingAnyTableOrView(String mutation) {
    db.update(mutation);
    var before = snapshot(false);
    var viewBefore = viewDefinition();
    var logBefore = rows("admin_interaction_log", false);
    var columnsBefore = db.queryForList("SELECT table_name,column_name,data_type,is_nullable,column_default "
        + "FROM information_schema.columns WHERE table_schema=? ORDER BY table_name,ordinal_position", schema);
    var indexesBefore = db.queryForList("SELECT indexname,indexdef FROM pg_indexes WHERE schemaname=? ORDER BY indexname", schema);

    assertThrows(FlywayException.class, () -> flyway("73").migrate());
    assertEquals(before, snapshot(false));
    assertEquals(viewBefore, viewDefinition());
    assertEquals(logBefore, rows("admin_interaction_log", false));
    assertEquals(columnsBefore, db.queryForList("SELECT table_name,column_name,data_type,is_nullable,column_default "
        + "FROM information_schema.columns WHERE table_schema=? ORDER BY table_name,ordinal_position", schema));
    assertEquals(indexesBefore, db.queryForList("SELECT indexname,indexdef FROM pg_indexes WHERE schemaname=? ORDER BY indexname", schema));
    assertEquals(42, tableCount());
    assertEquals(2, retiredColumnCount());
    assertTrue(legacyIndexExists());
    assertEquals("72", flyway("72").info().current().getVersion().getVersion());
    flyway("72").validate();
  }

  private Flyway flyway(String version) {
    return Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target(version).load();
  }

  private Map<String, String> snapshot(boolean omitRetiredColumns) {
    var result = new LinkedHashMap<String, String>();
    db.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=? "
        + "AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history' ORDER BY table_name", String.class, schema)
        .forEach(name -> result.put(name, rows(name, omitRetiredColumns)));
    return result;
  }

  private String rows(String table, boolean omitRetiredColumns) {
    assertTrue(table.matches("[a-z_]+"));
    String value = "to_jsonb(source_row)";
    if (omitRetiredColumns && table.equals("classrooms")) value += "-'invite_code'";
    if (omitRetiredColumns && table.equals("game_challenges")) value += "-'achievement_revision'";
    return db.queryForObject("SELECT COALESCE(jsonb_agg(value ORDER BY value::text),'[]'::jsonb)::text "
        + "FROM (SELECT " + value + " AS value FROM " + table + " source_row) snapshot_rows", String.class);
  }

  private Map<String, Object> viewDefinition() {
    return db.queryForMap("SELECT pg_get_viewdef(oid,true) AS definition,reloptions::text AS options "
        + "FROM pg_class WHERE oid='admin_interaction_log'::regclass");
  }

  private int tableCount() {
    return db.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? "
        + "AND table_type='BASE TABLE'", Integer.class, schema);
  }

  private int retiredColumnCount() {
    return db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND "
        + "((table_name='classrooms' AND column_name='invite_code') "
        + "OR (table_name='game_challenges' AND column_name='achievement_revision'))", Integer.class, schema);
  }

  private boolean legacyIndexExists() {
    return db.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, schema + ".uq_classroom_invite");
  }
}
