package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.dto.response.LessonProgressResponse;
import edu.algoventure.dto.response.PracticeHistoryEntryResponse;
import edu.algoventure.service.GameService;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.sql.Timestamp;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@Import(PersistenceFixture.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LegacyFlywayIntegrationTest {
  private static final String LEARNER = "legacy-learner";
  private static final String ASSIGNMENT = "legacy-mixed";
  private static final List<String> CURRENT_LESSONS = List.of("stack-push", "stack-pop", "stack-peek",
      "queue-enqueue", "queue-dequeue", "queue-peek", "tree-dfs", "tree-bfs", "bubble");

  @Autowired DataSource dataSource;
  @Autowired JdbcTemplate db;
  @Autowired TransactionTemplate transactions;
  @Autowired GameService game;

  @Test
  void upgradesPopulatedV8AndReconcilesV19WithoutChangingEvidenceOrScores() {
    String schema = "legacy_" + UUID.randomUUID().toString().replace("-", "");
    var zone = ZoneId.of("Asia/Ho_Chi_Minh");
    var monday = LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .atStartOfDay(zone).toOffsetDateTime();
    var learner = UsernamePasswordAuthenticationToken.authenticated("legacy-learner@example.test", null, List.of());

    try {
      flyway(schema, "8").migrate();
      var before = inSchema(schema, () -> {
        var connection = DataSourceUtils.getConnection(dataSource);
        try {
          ScriptUtils.executeSqlScript(connection, new ClassPathResource("fixtures/legacy-v8.sql"));
        } finally {
          DataSourceUtils.releaseConnection(connection, dataSource);
        }
        db.update("UPDATE lesson_completions SET completed_at=? WHERE id='linked-2'", monday);
        return history();
      });

      flyway(schema, "19").migrate();
      var oldScore = inSchema(schema, () -> {
        assertEquals(before, history());
        assertEquals("completed", progress("linked-traversal").get("status"));
        assertEquals(5, progress("linked-traversal").get("highest_stage"));
        assertEquals(4, assignedLessons().size());
        // Also exercise the upsert's insert path on a database missing a projection row.
        db.update("DELETE FROM lesson_progress WHERE user_id=? AND lesson_id='linked-search'", LEARNER);
        db.update("DELETE FROM assignment_progress WHERE assignment_id=? AND user_id=? AND lesson_id='bubble'",
            ASSIGNMENT, LEARNER);
        // Simulate a normalized row left behind when an assignment changed after V16.
        db.update("INSERT INTO assignment_lessons(assignment_id,lesson_id,sort_order) VALUES ('legacy-bst','bst',1)");
        // The current JPA mappings intentionally no longer target a V19 schema.
        // Compute the old leaderboard directly from its original evidence.
        return Map.of("all-time", oldScore(OffsetDateTime.parse("1970-01-01T00:00:00Z")),
            "weekly", oldScore(monday));
      });
      assertEquals(Map.of("all-time", 600L, "weekly", 100L), oldScore);

      var upgrade = flyway(schema, "20");
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      assertEquals("20", upgrade.info().current().getVersion().getVersion());
      upgrade.validate();
      assertEquals(0, upgrade.migrate().migrationsExecuted);

      inSchema(schema, () -> {
        assertEquals(before, history());
        assertProgress("linked-list", 3, "completed", monday);
        assertProgress("linked-traversal", 3, "in_progress", null);
        assertProgress("linked-search", 0, "in_progress", null);
        assertProgress("bubble", 1, "completed", OffsetDateTime.parse("2025-01-05T16:04:00Z"));
        assertEquals(oldScore.get("all-time").longValue(), oldScore(OffsetDateTime.parse("1970-01-01T00:00:00Z")));
        assertEquals(oldScore.get("weekly").longValue(), oldScore(monday));

        assertEquals(CURRENT_LESSONS, assignedLessons());
        assertEquals("Closed", db.queryForObject("SELECT status FROM assignments WHERE id='legacy-bst'", String.class));
        assertEquals(List.of("stack-push", "stack-pop", "stack-peek", "tree-dfs", "tree-bfs"),
            db.queryForList("""
                SELECT value FROM jsonb_array_elements_text(
                  (SELECT config::jsonb -> 'prerequisites' FROM algorithms WHERE id='bubble'))
                """, String.class));
        assertEquals("Draft", db.queryForObject("SELECT status FROM algorithms WHERE id='stack-push'", String.class));
        assertEquals("Draft", db.queryForObject("SELECT status FROM algorithms WHERE id='tree-dfs'", String.class));
        assertEquals(45, db.queryForObject("""
            SELECT (config_json::jsonb ->> 'timeLimit')::int FROM assignment_lessons
            WHERE assignment_id=? AND lesson_id='bubble'
            """, Integer.class, ASSIGNMENT));
        var results = db.queryForList("""
            SELECT assignment_id,user_id,lesson_id,completed_at FROM assignment_progress ORDER BY assignment_id,user_id,lesson_id
            """);
        assertEquals(List.of("bubble", "tree-bfs", "tree-dfs"),
            results.stream().map(row -> row.get("lesson_id")).toList());
        assertEquals(db.queryForList("""
            SELECT assignment_id,user_id,lesson_id,completed_at FROM assignment_completions
            WHERE assignment_id=? AND lesson_id IN ('bubble','tree-bfs','tree-dfs')
            ORDER BY assignment_id,user_id,lesson_id
            """, ASSIGNMENT), results);
        assertEquals(87, db.queryForObject("SELECT score FROM quiz_attempts WHERE id='legacy-quiz-attempt'", Integer.class));
        assertEquals(db.queryForList("SELECT * FROM learning_interactions"),
            db.queryForList("SELECT * FROM game_events"));
        assertEquals("bubble-run", db.queryForObject("""
            SELECT challenge.id FROM game_attempts attempt JOIN game_challenges challenge
              ON challenge.id=attempt.challenge_id AND challenge.user_id=attempt.user_id
            WHERE attempt.user_id=? AND attempt.client_attempt_id='bubble-run' AND challenge.assignment_id=?
            """, String.class, LEARNER, ASSIGNMENT));
        return null;
      });

      // Apply independent account migrations before testing consolidation's atomic failure.
      flyway(schema, "27").migrate();
      // An intentionally stale normalized row cannot be silently erased by consolidation.
      assertThrows(FlywayException.class, () -> flyway(schema, "28").migrate());
      inSchema(schema, () -> {
        assertEquals(before, history());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM assignment_lessons WHERE assignment_id='legacy-bst' AND lesson_id='bst'", Integer.class));
        assertNull(db.queryForObject("SELECT to_regclass(?)::text", String.class, schema + ".completion_records"));
        // Explicitly reconcile this test-created conflict, leaving all completion evidence intact.
        db.update("DELETE FROM assignment_lessons WHERE assignment_id='legacy-bst' AND lesson_id='bst'");
        return null;
      });
      assertEquals(1, flyway(schema, "28").migrate().migrationsExecuted);
      flyway(schema, "28").validate();
      inSchema(schema, () -> {
        assertEquals(before, consolidatedHistory());
        assertEquals(28, db.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? "
            + "AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history'", Integer.class, schema));
        assertEquals(CURRENT_LESSONS, assignedLessons());
        assertEquals(5, db.queryForObject("SELECT stage FROM completion_records WHERE id='partial-5'", Integer.class));
        return null;
      });

      flyway(schema, "33").migrate();
      assertEquals(8, flyway(schema, "41").migrate().migrationsExecuted);
      var beforeScoring = inSchema(schema, () -> db.queryForList(
          "SELECT * FROM flyway_schema_history ORDER BY installed_rank"));
      var current = flyway(schema, null);
      var pending=current.info().pending();
      assertEquals(pending.length,current.migrate().migrationsExecuted);
      assertEquals(pending[pending.length-1].getVersion(),current.info().current().getVersion());
      current.validate();
      inSchema(schema, () -> {
        assertEquals(beforeScoring, db.queryForList(
            "SELECT * FROM flyway_schema_history WHERE version IS NULL OR CAST(version AS numeric)<=41 ORDER BY installed_rank"));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM accepted_attempts WHERE valid_moves IS NOT NULL", Integer.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM game_stage_scores", Integer.class));
        assertEquals(before, consolidatedHistory());
        assertNull(db.queryForObject("SELECT joined_at FROM enrollments WHERE id='legacy-enrollment'", Timestamp.class));
        assertEquals(List.of(LEARNER), db.queryForList(
            "SELECT user_id FROM quiz_recipients WHERE quiz_id='legacy-quiz'", String.class));
        assertTrue(db.queryForObject("SELECT recipient_scoped FROM quizzes WHERE id='legacy-quiz'", Boolean.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM learning_attempts WHERE client_time_score IS NOT NULL", Integer.class));
        assertEquals(CURRENT_LESSONS, db.queryForList("""
            SELECT algorithm.algorithm_id FROM assignments assignment
            JOIN assignment_template_algorithms algorithm ON algorithm.assignment_template_id = assignment.assignment_template_id
            WHERE assignment.id = ? ORDER BY algorithm.sort_order
            """, String.class, ASSIGNMENT));
        assertEquals(List.of(LEARNER), db.queryForList(
            "SELECT user_id FROM assignment_recipients WHERE assignment_id = ?", String.class, ASSIGNMENT));
        var state = game.state(learner);
        assertEquals(List.of(1, 2, 3), state.getLinkedLevels().get("linked-list"));
        assertEquals(List.of(1, 3), state.getLinkedLevels().get("linked-traversal"));
        assertFalse(state.getCompleted().containsKey("linked-traversal"));
        assertTrue(state.getCompleted().get("tree-dfs"));
        assertTrue(state.getCompleted().get("tree-bfs"));
        String finished = monday.toInstant().toString();
        assertTrue(state.getLessonProgress().contains(
            new LessonProgressResponse("linked-list", 3, "completed", finished, finished)));
        assertEquals(List.of("2025-01-05", "2025-01-06"), state.getProfile().getPracticeDays());
        assertEquals(List.of(
            new PracticeHistoryEntryResponse("linked-list", "2025-01-05T17:01:00Z"),
            new PracticeHistoryEntryResponse("tree-traversal", "2025-01-05T17:00:00Z"),
            new PracticeHistoryEntryResponse("linked-list", "2025-01-05T16:05:00Z")), state.getProfile().getHistory());
        for (String period : oldScore.keySet()) {
          assertEquals(0L, game.leaderboard(learner, period).getPlayer().getScore());
        }
        return null;
      });
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test void mergesScoresByReceiptKeyAndPreservesNullableResults() {
    String schema = "score_merge_" + UUID.randomUUID().toString().replace("-", "");
    String fields = "user_id, client_attempt_id, configuration_version, valid_moves, verified_errors, score, stars, time_score";
    try {
      flyway(schema, "57").migrate();
      var scores = inSchema(schema, () -> {
        db.update("""
            INSERT INTO app_users(id,email,name,password_hash,role,status)
            VALUES ('scored','scored@example.test','Scored','fixture',2,0),
                   ('unscored','unscored@example.test','Unscored','fixture',2,0)
            """);
        db.update("""
            INSERT INTO algorithms(id,topic_id,name,difficulty,status,config)
            VALUES ('insertion','sorting','Insertion','Easy','Published','{}')
            """);
        long version = db.queryForObject("""
            INSERT INTO lesson_scoring_versions(lesson_id,formula,points_per_step,penalty_per_error,star_one,star_two,star_three)
            VALUES ('insertion','insertion_moves_v1',100,10,100,200,300) RETURNING version
            """, Long.class);
        db.update("""
            INSERT INTO accepted_attempts(user_id,client_attempt_id,lesson_id,stage,receipt_recorded,provenance)
            VALUES ('scored','same-attempt','insertion',1,true,'receipt'),
                   ('unscored','same-attempt','insertion',1,true,'receipt'),
                   ('scored','nullable','insertion',1,true,'receipt')
            """);
        db.update("INSERT INTO lesson_attempt_scores (" + fields + ") VALUES "
            + "('scored','same-attempt',?,3,1,290,2,720), ('scored','nullable',NULL,0,0,NULL,0,NULL)", version);
        db.execute("CREATE VIEW legacy_score_consumer AS SELECT score FROM lesson_attempt_scores");
        return db.queryForList("SELECT " + fields + " FROM lesson_attempt_scores ORDER BY user_id,client_attempt_id");
      });

      var upgrade = flyway(schema, "58");
      assertThrows(FlywayException.class, upgrade::migrate);
      inSchema(schema, () -> {
        assertEquals(0, db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=?"
            + " AND table_name='accepted_attempts' AND column_name='valid_moves'", Integer.class, schema));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM legacy_score_consumer", Integer.class));
        db.execute("DROP VIEW legacy_score_consumer");
        return null;
      });
      assertEquals(1, upgrade.migrate().migrationsExecuted);
      assertEquals(0, upgrade.migrate().migrationsExecuted);
      inSchema(schema, () -> {
        assertNull(db.queryForObject("SELECT to_regclass(?)::text", String.class, schema + ".lesson_attempt_scores"));
        assertEquals(scores, db.queryForList("SELECT " + fields + " FROM accepted_attempts"
            + " WHERE valid_moves IS NOT NULL ORDER BY user_id,client_attempt_id"));
        assertEquals(1, db.queryForObject("""
            SELECT count(*) FROM accepted_attempts WHERE user_id='unscored' AND client_attempt_id='same-attempt'
            AND num_nonnulls(configuration_version,valid_moves,verified_errors,score,stars,time_score)=0
            """, Integer.class));
        return null;
      });
      for (String invalid : List.of("valid_moves=129", "verified_errors=-1", "score=1280001", "stars=4", "time_score=1001",
          "valid_moves=NULL", "verified_errors=NULL", "stars=NULL", "configuration_version=-1")) {
        assertThrows(DataIntegrityViolationException.class, () -> inSchema(schema, () ->
            db.update("UPDATE accepted_attempts SET " + invalid + " WHERE user_id='scored' AND client_attempt_id='same-attempt'")), invalid);
      }
      assertThrows(DataIntegrityViolationException.class, () -> inSchema(schema, () ->
          db.update("UPDATE accepted_attempts SET time_score=0 WHERE user_id='unscored'")));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  @Test void retiresOnlyEmptyArchivesAndCopiesExactBubbleSnapshotsByAttemptOwner() {
    String schema = "retire_" + UUID.randomUUID().toString().replace("-", "");
    String action = "{ \"kind\" : \"play\", \"historicField\": null }";
    try {
      flyway(schema, "58").migrate();
      var upgrade = flyway(schema, "59");
      inSchema(schema, () -> {
        db.update("""
            INSERT INTO app_users(id,email,name,password_hash,role,status)
            VALUES ('one','one@example.test','One','fixture',2,0), ('two','two@example.test','Two','fixture',2,0)
            """);
        db.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES ('bubble','sorting','Bubble','Easy','Published','{}')");
        db.update("""
            INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status)
            VALUES ('one','shared','bubble','{}',now(),'completed'), ('two','shared','bubble','{}',now(),'completed')
            """);
        db.update("INSERT INTO bubble_next_actions VALUES ('one','shared',?)", action);
        db.update("INSERT INTO accepted_attempts(user_id,client_attempt_id,lesson_id,stage,receipt_recorded,provenance)"
            + " VALUES ('one','shared','bubble',1,true,'receipt')");
        db.update("INSERT INTO player_achievements(user_id,achievement_id,client_attempt_id) VALUES ('one','first','shared')");
        db.update("INSERT INTO achievement_rule_versions(revision,rule_id,name,description,icon,minimum_score,enabled)"
            + " VALUES (7,'custom','Historical rule','Archive','first',1,true)");
        db.update("INSERT INTO player_achievements(user_id,achievement_id,revision,client_attempt_id) VALUES ('one','custom',7,'shared')");
        db.update("INSERT INTO classrooms(id,instructor_id,name,name_key,description,level,invite_code)"
            + " VALUES ('class','one','Class','class','','basic','INVITE')");
        db.update("INSERT INTO materials(id,class_id,title,description,filename,size,type,content)"
            + " VALUES ('file','class','File','','notes.txt',3,'text/plain',decode('00ff80','hex'))");
        return null;
      });
      assertThrows(FlywayException.class, upgrade::migrate);
      inSchema(schema, () -> {
        assertEquals(7, db.queryForObject("SELECT revision FROM player_achievements WHERE achievement_id='custom'", Integer.class));
        db.update("DELETE FROM player_achievements WHERE revision=7");
        db.update("DELETE FROM achievement_rule_versions WHERE revision=7");
        return null;
      });
      assertThrows(FlywayException.class, upgrade::migrate);
      inSchema(schema, () -> {
        assertEquals("00ff80", db.queryForObject("SELECT encode(content,'hex') FROM materials", String.class));
        assertEquals(action, db.queryForObject("SELECT action_json FROM bubble_next_actions", String.class));
        return db.update("DELETE FROM materials");
      });

      assertEquals(1, upgrade.migrate().migrationsExecuted);
      upgrade.validate();
      inSchema(schema, () -> {
        assertEquals(action, db.queryForObject("SELECT bubble_next_action_json FROM learning_attempts WHERE user_id='one'", String.class));
        assertNull(db.queryForObject("SELECT bubble_next_action_json FROM learning_attempts WHERE user_id='two'", String.class));
        assertEquals("shared", db.queryForObject("SELECT client_attempt_id FROM player_achievements WHERE achievement_id='first'", String.class));
        for (String name : List.of("achievement_rule_versions", "quiz_materials", "materials", "bubble_next_actions"))
          assertNull(db.queryForObject("SELECT to_regclass(?)::text", String.class, schema + "." + name));
        assertEquals(37, db.queryForObject("SELECT count(*) FROM pg_tables WHERE schemaname=? AND tablename <> 'flyway_schema_history'",
            Integer.class, schema));
        return null;
      });
      assertThrows(DataIntegrityViolationException.class, () -> inSchema(schema, () ->
          db.update("INSERT INTO player_achievements(user_id,achievement_id) VALUES ('one','unknown')")));
      assertThrows(DataIntegrityViolationException.class, () -> inSchema(schema, () ->
          db.update("DELETE FROM accepted_attempts WHERE user_id='one'")));
    } finally {
      db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }
  }

  private Flyway flyway(String schema, String target) {
    var config = Flyway.configure().dataSource(dataSource).schemas(schema);
    if (target != null) config.target(target);
    return config.load();
  }

  private <T> T inSchema(String schema, Supplier<T> readOrWrite) {
    return transactions.execute(transaction -> {
      db.execute("SET LOCAL search_path TO " + schema);
      return readOrWrite.get();
    });
  }

  private List<String> assignedLessons() {
    return db.queryForList("SELECT lesson_id FROM assignment_lessons WHERE assignment_id=? ORDER BY sort_order",
        String.class, ASSIGNMENT);
  }

  private Map<String, Object> progress(String lessonId) {
    return db.queryForMap("""
        SELECT highest_stage,status,first_completed_at,last_completed_at FROM lesson_progress
        WHERE user_id=? AND lesson_id=?
        """, LEARNER, lessonId);
  }

  private void assertProgress(String lessonId, int highestStage, String status, OffsetDateTime completedAt) {
    var row = progress(lessonId);
    assertEquals(highestStage, row.get("highest_stage"));
    assertEquals(status, row.get("status"));
    var timestamp = completedAt == null ? null : Timestamp.from(completedAt.toInstant());
    assertEquals(timestamp, row.get("first_completed_at"));
    assertEquals(timestamp, row.get("last_completed_at"));
  }

  private List<List<Map<String, Object>>> history() {
    return List.of(
        db.queryForList("SELECT * FROM lesson_completions ORDER BY user_id,lesson_id,stage"),
        db.queryForList("SELECT * FROM practice_events ORDER BY user_id,client_id"),
        db.queryForList("SELECT * FROM quiz_attempts ORDER BY id"),
        db.queryForList("SELECT id,class_id,user_id FROM enrollments ORDER BY id"),
        db.queryForList("SELECT user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count FROM learning_attempts ORDER BY user_id,client_attempt_id"),
        db.queryForList("SELECT * FROM learning_interactions ORDER BY user_id,client_attempt_id,sequence_no"),
        db.queryForList("SELECT * FROM bubble_challenges ORDER BY id"),
        db.queryForList("""
            SELECT * FROM assignment_completions WHERE lesson_id IN ('stack','queue','tree-traversal','bst','bubble')
            ORDER BY assignment_id,user_id,lesson_id
            """));
  }

  private long oldScore(OffsetDateTime since) {
    return db.queryForObject("""
        SELECT COUNT(*) * 100 FROM (
          SELECT lesson_id,
                 CASE WHEN lesson_id LIKE 'linked-%' THEN MAX(completed_at) ELSE MIN(completed_at) END AS completed_at
          FROM lesson_completions
          WHERE user_id=? AND (lesson_id NOT LIKE 'linked-%' OR stage IN (1,2,3))
          GROUP BY lesson_id
          HAVING lesson_id NOT LIKE 'linked-%' OR COUNT(DISTINCT stage)=3
        ) earned WHERE completed_at>=?
        """, Long.class, LEARNER, since);
  }

  private List<List<Map<String,Object>>> consolidatedHistory() {
    return List.of(
        db.queryForList("SELECT id,user_id,lesson_id,stage,completed_at FROM completion_records WHERE assignment_id IS NULL AND award_recorded ORDER BY user_id,lesson_id,stage"),
        db.queryForList("SELECT practice_event_id AS id,user_id,client_attempt_id AS client_id,lesson_id,stage,completed_at FROM accepted_attempts WHERE practice_event_id IS NOT NULL ORDER BY user_id,client_attempt_id"),
        db.queryForList("SELECT * FROM quiz_attempts ORDER BY id"),
        db.queryForList("SELECT id,class_id,user_id FROM enrollments ORDER BY id"),
        db.queryForList("SELECT user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count FROM learning_attempts ORDER BY user_id,client_attempt_id"),
        db.queryForList("SELECT * FROM learning_interactions ORDER BY user_id,client_attempt_id,sequence_no"),
        db.queryForList("SELECT id,user_id,input_json,assignment_id,difficulty FROM game_challenges WHERE lesson_id='bubble' ORDER BY id"),
        db.queryForList("""
            SELECT assignment_id,user_id,lesson_id,completed_at FROM completion_records
            WHERE assignment_id IS NOT NULL AND award_recorded
              AND lesson_id IN ('stack','queue','tree-traversal','bst','bubble')
            ORDER BY assignment_id,user_id,lesson_id
            """));
  }
}
