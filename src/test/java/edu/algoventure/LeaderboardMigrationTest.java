package edu.algoventure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class LeaderboardMigrationTest {
  @ParameterizedTest
  @ValueSource(strings = {"73", "75"})
  void upgradesWithOrWithoutTheAccountOutbox(String baseline) throws Exception {
    var source = new DriverManagerDataSource(System.getenv("TEST_DB_URL"),
        System.getenv("TEST_DB_USER"), System.getenv("TEST_DB_PASSWORD"));
    String schema = "ranking_" + UUID.randomUUID().toString().replace("-", "");
    var config = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema);
    try (var connection = source.getConnection()) {
      config.target(baseline).load().migrate();
      connection.setSchema(schema);
      var db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      db.update("""
          INSERT INTO app_users(id,email,name,password_hash,role,status)
          VALUES ('learner','score@example.test','Learner','fixture',2,0)
          """);
      db.update("""
          INSERT INTO algorithms(id,topic_id,name,difficulty,status,config)
          VALUES ('bubble','sorting','Bubble','Easy','Published','{}')
          """);
      db.update("""
          INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status,event_count)
          SELECT 'learner', id, 'bubble','{}',now(),'completed',1
          FROM (VALUES ('ok'),('reported'),('legacy'),('missing')) attempts(id)
          """);
      db.update("""
          INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation)
          SELECT 'learner',id,1,id,'completed',now(),'{}',grade FROM (VALUES
            ('ok','{"attemptOutcome":{"verified":true,"status":"completed"}}'),
            ('reported','{"attemptOutcome":{"verified":false,"status":"completed"}}'),
            ('legacy','not JSON')) events(id,grade)
          """);
      db.update("""
          INSERT INTO game_stage_scores(user_id,client_attempt_id,lesson_id,stage,time_score,stars,
                                        valid_moves,verified_errors,terminal,ranked,earned_at)
          SELECT user_id,client_attempt_id,lesson_id,stage,1000,3,1,0,stage=2,true,now()
          FROM learning_attempts CROSS JOIN generate_series(1,2) AS stages(stage)
          """);
      db.update("DELETE FROM leaderboard_outbox WHERE user_id='learner'");
      var flyway = config.target("76").load();
      assertEquals(baseline.equals("75") ? 1 : 2, flyway.migrate().migrationsExecuted);
      flyway.validate();
      assertEquals(List.of("75", "76"), db.queryForList("""
          SELECT version FROM flyway_schema_history WHERE version IN ('75','76') AND success ORDER BY installed_rank
          """, String.class));
      assertEquals(List.of("ok"), db.queryForList(
          "SELECT client_attempt_id FROM game_stage_scores WHERE terminal AND ranked", String.class));
      assertEquals(4, db.queryForObject("SELECT count(*) FROM game_stage_scores WHERE NOT terminal AND ranked", Integer.class));
      assertEquals(8, db.queryForObject("SELECT count(*) FROM game_stage_scores", Integer.class));
      assertEquals(1, db.queryForObject("SELECT count(*) FROM leaderboard_outbox WHERE user_id='learner'", Integer.class));
      assertEquals(0, flyway.migrate().migrationsExecuted);
    } finally {
      new JdbcTemplate(source).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }
}
