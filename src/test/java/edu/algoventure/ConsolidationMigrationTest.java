package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Uses a fresh, test-owned schema; never boots the app or accesses existing application rows. */
class ConsolidationMigrationTest {
  private DataSource source;
  private Connection connection;
  private JdbcTemplate db;
  private String schema;

  @BeforeEach void populatedV23() throws Exception {
    String url=System.getenv("CONSOLIDATION_TEST_DB_URL");
    if(url==null || url.isBlank()) url=System.getenv("TEST_DB_URL");
    assertNotNull(url,"Set CONSOLIDATION_TEST_DB_URL or TEST_DB_URL to the dedicated PostgreSQL test database");
    source=new DriverManagerDataSource(url,System.getenv().getOrDefault("TEST_DB_USER","postgres"),
        System.getenv().getOrDefault("TEST_DB_PASSWORD",""));
    schema="consolidation_"+UUID.randomUUID().toString().replace("-","");
    flyway("23").migrate();
    connection=source.getConnection();
    connection.setSchema(schema);
    db=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
    ScriptUtils.executeSqlScript(connection,new ClassPathResource("fixtures/consolidation-v23.sql"));
  }

  @AfterEach void removeOnlyOwnedSchema() throws Exception {
    if(connection!=null) connection.close();
    if(source!=null && schema!=null && schema.matches("consolidation_[0-9a-f]{32}"))
      new JdbcTemplate(source).execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
  }

  private Flyway flyway(String version) {
    return Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target(version).load();
  }

  @Test void consolidatesTo22TablesWithoutInventingAwardsTimestampsOrProfiles() {
    var usersBefore=db.queryForList("SELECT to_jsonb(account)::text FROM app_users account ORDER BY id",String.class);
    var attemptsBefore=table("learning_attempts");
    var eventsBefore=table("learning_interactions");
    var progressBefore=table("lesson_progress");
    var activityBefore=table("learner_activity_days");
    assertEquals(1,flyway("24").migrate().migrationsExecuted);
    flyway("24").validate();
    assertEquals(0,flyway("24").migrate().migrationsExecuted);
    assertEquals(22,applicationTableCount());
    assertEquals(usersBefore,db.queryForList("SELECT (to_jsonb(account)-ARRAY['game_id','display_name','avatar','avatar_image'])::text "
        +"FROM app_users account ORDER BY id",String.class));
    assertEquals(attemptsBefore,table("learning_attempts"));
    assertEquals(eventsBefore,table("learning_interactions"));
    assertEquals(progressBefore,table("lesson_progress"));
    assertEquals(activityBefore,table("learner_activity_days"));
    assertEquals("data:image/png;base64,original-image-evidence",db.queryForObject(
        "SELECT avatar_image FROM app_users WHERE id='u1'",String.class));
    assertEquals("Original Display",db.queryForObject("SELECT display_name FROM app_users WHERE id='u1'",String.class));
    assertEquals(1000000010L,db.queryForObject("SELECT game_id FROM app_users WHERE id='u1'",Long.class));
    assertNull(db.queryForObject("SELECT game_id FROM app_users WHERE id='teacher'",Long.class));
    assertEquals(1000000901L,db.queryForObject("SELECT nextval('app_users_game_id_seq')",Long.class));
    assertNull(db.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema=? "
        +"AND table_name='app_users' AND column_name='game_id'",String.class,schema));
    assertEquals(3,db.queryForObject("SELECT count(*) FROM assignment_lessons",Integer.class));
    assertTrue(db.queryForObject("SELECT configured FROM assignment_lessons WHERE assignment_id='a1' AND lesson_id='bubble'",Boolean.class));
    assertFalse(db.queryForObject("SELECT configured FROM assignment_lessons WHERE assignment_id='a1' AND lesson_id='selection'",Boolean.class));
    assertFalse(db.queryForObject("SELECT configured FROM assignment_lessons WHERE assignment_id='a2'",Boolean.class));
    assertEquals("[3, 1, 2]",db.queryForObject("SELECT input_json FROM game_challenges WHERE id='bubble-only'",String.class));
    assertNull(db.queryForObject("SELECT issued_at FROM game_challenges WHERE id='bubble-only'",Object.class));
    assertTrue(db.queryForObject("SELECT issued_at='2021-01-01T01:02:03.456789Z'::timestamptz FROM game_challenges WHERE id='bubble-copy'",Boolean.class));
    db.update("INSERT INTO game_challenges(id,user_id,lesson_id,difficulty,input_json) VALUES('future','u1','bubble','easy','[2,1]')");
    assertTrue(db.queryForObject("SELECT issued_at IS NOT NULL FROM game_challenges WHERE id='future'",Boolean.class));

    assertEquals(3,db.queryForObject("SELECT count(*) FROM accepted_attempts",Integer.class));
    assertTrue(db.queryForObject("SELECT receipt_recorded AND practice_event_id='practice-linked-receipt' "
        +"AND assignment_id='a1' AND completed_at='2022-02-01T02:03:04.123456Z'::timestamptz "
        +"FROM accepted_attempts WHERE user_id='u1' AND client_attempt_id='accepted-standard'",Boolean.class));
    assertTrue(db.queryForObject("SELECT NOT receipt_recorded AND provenance='legacy_practice' AND assignment_id IS NULL "
        +"AND practice_event_id='practice-only' FROM accepted_attempts WHERE client_attempt_id='legacy-attempt'",Boolean.class));
    assertTrue(db.queryForObject("SELECT receipt_recorded AND practice_event_id IS NULL AND completed_at IS NULL "
        +"AND assignment_id='a2' FROM accepted_attempts WHERE client_attempt_id='receipt-only-custom'",Boolean.class));
    assertEquals(5,db.queryForObject("SELECT count(*) FROM completion_records",Integer.class));
    assertTrue(db.queryForObject("SELECT stage=5 AND award_recorded AND assignment_id IS NULL "
        +"FROM completion_records WHERE id='historical-stage-five'",Boolean.class));
    assertTrue(db.queryForObject("SELECT award_recorded AND progress_recorded "
        +"AND completed_at='2022-03-01T02:03:04.123456Z'::timestamptz "
        +"AND progress_completed_at='2022-03-04T02:03:04.123456Z'::timestamptz "
        +"FROM completion_records WHERE assignment_id='a1' AND user_id='u1'",Boolean.class));
    assertTrue(db.queryForObject("SELECT NOT award_recorded AND completed_at IS NULL AND progress_recorded "
        +"AND progress_status='completed' AND progress_completed_at='2022-03-05T02:03:04.123456Z'::timestamptz "
        +"FROM completion_records WHERE assignment_id='a2'",Boolean.class));
    assertTrue(db.queryForObject("SELECT award_recorded AND NOT progress_recorded AND progress_completed_at IS NULL "
        +"FROM completion_records WHERE assignment_id='a1' AND user_id='u2'",Boolean.class));
    assertEquals(0,db.queryForObject("SELECT count(*) FROM pg_constraint WHERE connamespace=?::regnamespace AND NOT convalidated",Integer.class,schema));
  }

  @Test void retainsExactCompatibilityMirrorsAndVerifiableChallengeAssociations() {
    mirrorAttemptsAndEvents();
    db.update("INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status) "
        +"VALUES('u2','independent-attempt','linear','{\"serverChallengeId\":\"generic-challenge\"}',CURRENT_TIMESTAMP,'in_progress')");
    db.update("INSERT INTO game_attempts SELECT user_id,client_attempt_id,'generic-challenge',lesson_id,metadata,started_at,received_at,updated_at,status,event_count "
        +"FROM learning_attempts WHERE client_attempt_id='independent-attempt'");
    var attempts=table("learning_attempts");
    var events=table("learning_interactions");
    flyway("24").migrate();
    assertEquals(attempts,table("learning_attempts"));
    assertEquals(events,table("learning_interactions"));
    assertEquals(22,applicationTableCount());
  }

  @Test void retainsUncalledSequenceStateAndAdvancesPastExplicitIds() {
    db.execute("SELECT setval(pg_get_serial_sequence('learner_profiles','game_id'),1000000950,FALSE)");
    flyway("24").migrate();
    assertEquals(1000000950L,db.queryForObject("SELECT nextval('app_users_game_id_seq')",Long.class));
  }

  @Test void repairsOnlySequencePositionBelowPreservedExplicitIds() {
    db.execute("SELECT setval(pg_get_serial_sequence('learner_profiles','game_id'),1000000000,FALSE)");
    flyway("24").migrate();
    assertEquals(1000000021L,db.queryForObject("SELECT nextval('app_users_game_id_seq')",Long.class));
  }

  @Test void scopeUniquenessAndEvidenceChecksPreventAmbiguousFutureRows() {
    flyway("24").migrate();
    assertThrows(DataIntegrityViolationException.class,()->db.update("INSERT INTO completion_records "
        +"SELECT 'duplicate-map',user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,progress_recorded,progress_status,progress_completed_at "
        +"FROM completion_records WHERE id='original-map-id'"));
    assertThrows(DataIntegrityViolationException.class,()->db.update("INSERT INTO completion_records "
        +"SELECT 'duplicate-assignment',user_id,lesson_id,stage,assignment_id,completed_at,award_recorded,progress_recorded,progress_status,progress_completed_at "
        +"FROM completion_records WHERE assignment_id='a1' AND user_id='u1'"));
    assertThrows(DataIntegrityViolationException.class,()->db.update("UPDATE accepted_attempts SET completed_at=CURRENT_TIMESTAMP "
        +"WHERE client_attempt_id='receipt-only-custom'"));
    assertThrows(DataIntegrityViolationException.class,()->db.update("UPDATE completion_records SET award_recorded=TRUE WHERE assignment_id='a2'"));
    assertThrows(DataIntegrityViolationException.class,()->db.update("UPDATE app_users SET avatar='fox' WHERE id='teacher'"));
  }

  static Stream<Arguments> unsafeSources() {
    return Stream.of(
      Arguments.of("unmigrated sessions","INSERT INTO learner_sessions VALUES('hash','u1',CURRENT_TIMESTAMP)"),
      Arguments.of("unmigrated external identity","INSERT INTO game_classroom_accounts VALUES(987654321,'u1')"),
      Arguments.of("receipt/practice disagreement","UPDATE lesson_completion_receipts SET stage=2 WHERE client_attempt_id='accepted-standard'"),
      Arguments.of("challenge collision","UPDATE game_challenges SET input_json='[9,8]' WHERE id='bubble-copy'"),
      Arguments.of("stale projection lesson","INSERT INTO assignment_lessons VALUES('a1','linear',3,'{}')"),
      Arguments.of("stale projection config","UPDATE assignment_lessons SET config_json='{\"timeLimit\":4}' WHERE assignment_id='a1'"),
      Arguments.of("stale projection order","UPDATE assignment_lessons SET sort_order=2 WHERE assignment_id='a1'"),
      Arguments.of("duplicate lesson JSON","UPDATE assignments SET lesson_ids='[\"bubble\",\"bubble\"]' WHERE id='a1'"),
      Arguments.of("unknown lesson JSON","UPDATE assignments SET lesson_ids='[\"missing\"]' WHERE id='a2'"),
      Arguments.of("orphan config JSON","UPDATE assignments SET lesson_configs='{\"linear\":{}}' WHERE id='a1'"),
      Arguments.of("late generated ID collision","UPDATE lesson_completions SET id=md5('assignment-completion:' || jsonb_build_array('a1','u1','bubble')::text)::uuid::text WHERE id='original-map-id'")
    );
  }

  @ParameterizedTest(name="{0}") @MethodSource("unsafeSources")
  void refusesConflictsAndRollsBackEverySchemaAndDataChange(String name,String mutation) {
    db.execute(mutation);
    assertAtomicFailure();
  }

  @Test void rejectsCompatibilityDataDriftWithoutDroppingCanonicalOrLegacyRows() {
    mirrorAttemptsAndEvents();
    db.update("UPDATE game_events SET evaluation='{\"lost\":true}'");
    assertAtomicFailure();
  }

  @Test void rejectsCompatibilityAttemptMissingFromCanonicalStore() {
    db.update("INSERT INTO game_attempts VALUES('u2','not-in-learning',NULL,'linear','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'in_progress',0)");
    assertAtomicFailure();
  }

  @Test void rejectsUnrepresentedChallengeWhenMetadataKeyIsAbsentRatherThanAcceptingSqlNull() {
    db.update("INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status) "
        +"VALUES('u2','different-attempt','linear','{}',CURRENT_TIMESTAMP,'in_progress')");
    db.update("INSERT INTO game_attempts SELECT user_id,client_attempt_id,'generic-challenge',lesson_id,metadata,started_at,received_at,updated_at,status,event_count "
        +"FROM learning_attempts WHERE client_attempt_id='different-attempt'");
    assertAtomicFailure();
  }

  private void mirrorAttemptsAndEvents() {
    db.update("INSERT INTO game_attempts SELECT user_id,client_attempt_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count FROM learning_attempts");
    db.update("INSERT INTO game_events SELECT * FROM learning_interactions");
  }

  private void assertAtomicFailure() {
    var before=snapshot();
    var sequence=db.queryForMap("SELECT last_value,is_called FROM learner_profiles_game_id_seq");
    assertThrows(FlywayException.class,()->flyway("24").migrate());
    assertEquals(before,snapshot());
    assertEquals(sequence,db.queryForMap("SELECT last_value,is_called FROM learner_profiles_game_id_seq"));
    assertEquals(31,applicationTableCount());
    assertEquals("23",flyway("23").info().current().getVersion().getVersion());
    assertNull(db.queryForObject("SELECT to_regclass(?)::text",String.class,schema+".app_users_game_id_seq"));
    assertEquals(0,db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name='app_users' AND column_name='game_id'",Integer.class,schema));
    assertEquals(2,db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name='assignments' AND column_name IN ('lesson_ids','lesson_configs')",Integer.class,schema));
  }

  private Map<String,String> snapshot() {
    var result=new LinkedHashMap<String,String>();
    db.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE' "
        +"AND table_name<>'flyway_schema_history' ORDER BY table_name",String.class,schema).forEach(name->result.put(name,table(name)));
    return result;
  }

  private String table(String name) {
    assertTrue(name.matches("[a-z_]+"));
    return db.queryForObject("SELECT COALESCE(jsonb_agg(to_jsonb(source_row) ORDER BY to_jsonb(source_row)::text),'[]'::jsonb)::text FROM "+name+" source_row",String.class);
  }

  private int applicationTableCount() {
    return db.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE' "
        +"AND table_name<>'flyway_schema_history'",Integer.class,schema);
  }
}
