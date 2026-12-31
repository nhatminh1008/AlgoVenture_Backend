package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.repository.QuizRepository;
import edu.algoventure.service.ClassroomLifecycle;
import edu.algoventure.service.ClassroomResults;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClassroomLegacyMigrationIntegrationTest {
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired ClassroomLifecycle lifecycle;
    @Autowired ClassroomResults results;
    @Autowired QuizRepository quizzes;

    @Test
    void v96RestoresOnlyProvableUnconsumedQuizGrants() {
        var schema = "legacy_grants_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(source).schemas(schema).target("96").load().migrate();
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO " + schema);
                db.update("""
                    INSERT INTO app_users(id,email,name,password_hash,role,status)
                    SELECT id,id||'@example.test',id,'unused',CASE WHEN id='teacher' THEN 1 ELSE 2 END,0
                    FROM unnest(ARRAY['teacher','away','returned','used','unproven','removed','expired']) AS u(id)
                    """);
                db.update("INSERT INTO classrooms(id,instructor_id,name,name_key,description,level) VALUES ('room','teacher','C','c','','basic')");
                db.update("""
                    INSERT INTO quizzes(id,class_id,title,description,status,questions,due,recipient_scoped,publication_recipients)
                    VALUES ('quiz','room','Quiz','','Published','[]','2020-01-01',true,
                            '["away","returned","used","unproven","removed","expired"]')
                    """);
                for (String uid:List.of("away","returned","used","unproven","removed","expired")) {
                    db.update("INSERT INTO quiz_recipients(quiz_id,user_id) VALUES ('quiz',?)",uid);
                    db.update("""
                        INSERT INTO classroom_rights(work_id,user_id,deadline,replacement_at,replacement_reason)
                        VALUES ('quiz',?,now()+cast(? as interval),now()-interval '1 hour','confirmed')
                        """,uid,uid.equals("expired")?"-1 hour":"1 day");
                    db.update("""
                        INSERT INTO quiz_sessions(id,quiz_id,user_id,started_at,ended_at,device_id,presentation,end_reason)
                        VALUES (?,'quiz',?,now()-interval '3 hours',now()-interval '2 hours','A','[]','REPLACED')
                        """,uid,uid);
                    if (!uid.equals("unproven")) db.update("""
                        INSERT INTO classroom_incidents(work_id,user_id,status,reason) VALUES ('quiz',?,'RESOLVED','confirmed')
                        """,uid);
                    if (uid.equals("returned")) db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES ('back','room',?)",uid);
                    else db.update("INSERT INTO classroom_departures(class_id,user_id,removed,reason) VALUES ('room',?,?,'recorded')",
                            uid,uid.equals("removed"));
                }
                db.update("""
                    INSERT INTO quiz_sessions(id,quiz_id,user_id,started_at,ended_at,device_id,presentation,end_reason)
                    VALUES ('second','quiz','used',now()-interval '30 minutes',now()-interval '25 minutes','A','[]','SUBMITTED')
                    """);
            });
            var upgrade=Flyway.configure().dataSource(source).schemas(schema).load();
            upgrade.migrate();
            assertEquals(0,upgrade.migrate().migrationsExecuted);
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO " + schema);
                assertEquals(List.of("away","returned"),db.queryForList(
                    "SELECT user_id FROM classroom_rights WHERE work_id='quiz' AND replacement ORDER BY user_id",String.class));
                assertEquals(7,db.queryForObject("SELECT count(*) FROM quiz_sessions WHERE quiz_id='quiz'",Integer.class));
                assertEquals(1,db.queryForObject("SELECT count(*) FROM enrollments WHERE class_id='room'",Integer.class));
                assertTrue(results.load("room","returned").students().getFirst().results().getFirst().canPlay());
            });
        } finally {
            db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void upgradeRetainsReceiptsAndSeparatesInvalidMakeupLinks() {
        var schema="legacy_makeup_"+UUID.randomUUID().toString().replace("-","");
        try {
            Flyway.configure().dataSource(source).schemas(schema).target("89").load().migrate();
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO "+schema);
                db.update("""
                    INSERT INTO app_users(id,email,name,password_hash,role,status)
                    SELECT id,id||'@example.test',id,'unused',CASE WHEN id='teacher' THEN 1 ELSE 2 END,0
                    FROM unnest(ARRAY['teacher','student','other','late']) AS u(id)
                    """);
                db.update("INSERT INTO classrooms(id,instructor_id,name,name_key,description,level) VALUES ('room','teacher','C','c','','basic')");
                db.update("""
                    INSERT INTO quizzes(id,class_id,title,description,status,questions,recipient_scoped,publication_recipients) VALUES
                    ('root','room','Quiz','','Closed','[]',true,'["student","other"]'),
                    ('first','room','Quiz A','','Published','[]',true,'["student"]'),
                    ('second','room','Quiz B','','Published','[]',true,'["other"]')
                    """);
                db.update("UPDATE classroom_work SET parent_id='root' WHERE id IN ('first','second')");
                db.update("""
                    INSERT INTO quiz_recipients(quiz_id,user_id) VALUES
                    ('root','student'),('root','other'),('first','student'),('first','late'),('first','other'),('second','other')
                    """);
                db.update("""
                    INSERT INTO quiz_sessions(id,user_id,quiz_id,device_id,started_at,presentation,ended_at,end_reason)
                    VALUES ('invalid','late','first','A',now(),'{}',null,null),
                           ('session','student','root','A',now(),'{}',now(),'SUBMITTED')
                    """);
                db.update("""
                    INSERT INTO quiz_attempts(id,user_id,quiz_id,client_id,result,submitted_at,score)
                    VALUES ('grade','student','root','session','{}',now(),80),('keep','other','first','duplicate','{}',now(),75)
                    """);
                db.update("INSERT INTO assignment_templates(id,instructor_id,title,description) VALUES ('template','teacher','G','')");
                db.update("""
                    INSERT INTO assignments(id,class_id,title,description,status,due,assignment_template_id) VALUES
                    ('game','room','G','','Closed','2099-01-01','template'),
                    ('retry','room','R','','Active','2099-01-01','template')
                    """);
                db.update("UPDATE classroom_work SET parent_id='game' WHERE id='retry'");
                db.update("INSERT INTO assignment_recipients(assignment_id,user_id) VALUES ('game','student'),('retry','student'),('retry','late')");
            });
            var upgrade=Flyway.configure().dataSource(source).schemas(schema).load();
            upgrade.migrate();
            assertEquals(0,upgrade.migrate().migrationsExecuted);
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO "+schema);
                assertEquals(3,db.queryForObject("SELECT count(*) FROM classroom_invalid_makeup_links",Integer.class));
                assertEquals("student",db.queryForObject("SELECT user_id FROM quiz_recipients WHERE quiz_id='first'",String.class));
                assertEquals("other",db.queryForObject("SELECT user_id FROM quiz_recipients WHERE quiz_id='second'",String.class));
                assertEquals("student",db.queryForObject("SELECT user_id FROM assignment_recipients WHERE assignment_id='retry'",String.class));
                assertEquals("UNASSIGNED",db.queryForObject("SELECT end_reason FROM quiz_sessions WHERE id='invalid'",String.class));
                assertEquals(2,db.queryForObject("SELECT count(*) FROM quiz_attempts",Integer.class));
                db.update("DELETE FROM quiz_attempts WHERE id='grade'");
                assertEquals(80,db.queryForObject("SELECT score FROM quiz_recorded_attempts WHERE id='grade'",Integer.class));
            });
        } finally {
            db.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
        }
    }

    @Test
    void upgradePinsRecipientsAndSealsAPartialGameOnLeaveWithoutRegrading() {
        var schema = "legacy_class_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(source).schemas(schema).target("84").load().migrate();
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO " + schema);
                populate();
            });
            var upgrade = Flyway.configure().dataSource(source).schemas(schema).target("85").load();
            assertEquals(1, upgrade.migrate().migrationsExecuted);
            assertEquals(0, upgrade.migrate().migrationsExecuted);
            // Exercise the live services only after the old data has reached the running schema.
            Flyway.configure().dataSource(source).schemas(schema).load().migrate();
            tx.executeWithoutResult(status -> {
                db.execute("SET LOCAL search_path TO " + schema);
                verifyRecipients();
                verifyGameRights();
                leaveAndReturn();
            });
        } finally {
            db.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private void populate() {
        db.update("""
            INSERT INTO app_users(id,email,name,password_hash,role,status)
            SELECT id, id || '@example.test', id, 'unused', CASE WHEN id='teacher' THEN 1 ELSE 2 END, 0
              FROM unnest(ARRAY['teacher','student','late','unknown','from-list','issued','replacement','away','removed']) AS u(id)
            """);
        db.update("""
            INSERT INTO classrooms(id,instructor_id,name,name_key,description,level)
            VALUES ('room','teacher','Legacy','legacy','','basic')
            """);
        db.update("""
            INSERT INTO enrollments(id,class_id,user_id) VALUES
            ('before','room','student'), ('not-assigned','room','unknown')
            """);
        db.update("""
            INSERT INTO classroom_departures(class_id,user_id,removed,reason)
            VALUES ('room','away',false,null), ('room','removed',true,'Misconduct')
            """);
        db.update("""
            INSERT INTO quizzes(id,class_id,title,description,status,questions,publication_recipients) VALUES
            ('quiz','room','Quiz','','Published','[]','["from-list","missing-account"]'),
            ('empty','room','Undocumented','','Published','[]',null),
            ('draft','room','Draft','','Draft','[]',null)
            """);
        db.update("""
            INSERT INTO quiz_attempts(id,user_id,quiz_id,client_id,result,score)
            VALUES ('receipt','student','quiz','student-run','{}',80), ('other','away','quiz','away-run','{}',60)
            """);
        db.update("""
            INSERT INTO quiz_sessions(id,user_id,quiz_id,device_id,started_at,presentation)
            VALUES ('open','issued','quiz','A',now(),'{}')
            """);
        db.update("INSERT INTO quiz_recipients(quiz_id,user_id) VALUES ('quiz','replacement')");
        db.update("""
            INSERT INTO algorithms(id,topic_id,name,difficulty,status,config)
            VALUES ('bubble','sorting','Bubble','Easy','Published','{}') ON CONFLICT DO NOTHING
            """);
        db.update("""
            INSERT INTO assignment_templates(id,instructor_id,title,description)
            VALUES ('template','teacher','Game','')
            """);
        db.update("""
            INSERT INTO assignment_template_algorithms(assignment_template_id,algorithm_id,sort_order,config_json,configured)
            VALUES ('template','bubble',1,'{"stages":[{"stage":1},{"stage":3}]}',true)
            """);
        db.update("""
            INSERT INTO assignments(id,class_id,title,description,status,due,assignment_template_id)
            VALUES ('game','room','Game','','Active','2099-01-01','template')
            """);
        db.update("""
            INSERT INTO assignment_recipients(assignment_id,user_id)
            SELECT 'game',id FROM app_users WHERE id IN ('student','unknown','issued','replacement','away','removed')
            """);
        db.update("""
            INSERT INTO accepted_attempts(user_id,client_attempt_id,lesson_id,stage,assignment_id,receipt_recorded,
                completed_at,provenance,valid_moves,verified_errors,stars,score,time_score)
            SELECT id,'first','bubble',1,'game',true,now()-interval '1 day','receipt',5,0,3,800,800
            FROM app_users WHERE id IN ('student','away','removed','replacement')
            """);
        db.update("""
            INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at)
            VALUES ('issued-run','issued','bubble','game','easy','[]',now())
            """);
        db.update("""
            INSERT INTO classroom_rights(work_id,user_id,deadline,replacement,replacement_at)
            VALUES ('game','replacement','2099-02-01',true,now())
            """);
    }

    private void verifyRecipients() {
        assertEquals(List.of("away","from-list","issued","replacement","student"),
                db.queryForList("SELECT user_id FROM quiz_recipients WHERE quiz_id='quiz' ORDER BY user_id", String.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM quiz_recipients WHERE quiz_id='empty'", Integer.class));
        assertEquals(List.of("draft"), db.queryForList("SELECT id FROM quizzes WHERE NOT recipient_scoped", String.class));
        db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES ('later','room','late')");
        for (String id : List.of("unknown","late")) {
            assertTrue(quizzes.findLearnerQuizzes("room",id,true).isEmpty());
            assertTrue(quizzes.lockForSubmission("quiz",id).isEmpty());
        }
        assertEquals(1, quizzes.findLearnerQuizzes("room","student",true).size());
        assertEquals(60.0, results.history("away").getFirst().results().stream()
                .filter(r -> "quiz".equals(r.id())).findFirst().orElseThrow().score());
    }

    private void verifyGameRights() {
        assertEquals(List.of("away","issued","removed","student"), db.queryForList(
                "SELECT user_id FROM classroom_rights WHERE work_id='game' AND started_at IS NOT NULL ORDER BY user_id",
                String.class));
        assertTrue(db.queryForObject("SELECT replacement FROM classroom_rights WHERE user_id='replacement'", Boolean.class));
        assertEquals("LEFT_CLASS", db.queryForObject("SELECT end_reason FROM classroom_rights WHERE user_id='away'", String.class));
        assertEquals("REMOVED", db.queryForObject("SELECT end_reason FROM classroom_rights WHERE user_id='removed'", String.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM classroom_notices", Integer.class));
    }

    private void leaveAndReturn() {
        lifecycle.confirmLeave("room","student","game");
        lifecycle.leave("room","student",false,null);
        db.update("DELETE FROM enrollments WHERE user_id='student'");
        var past = results.history("student").getFirst().results();
        assertEquals(2, past.size());
        assertEquals(80.0, past.stream().filter(r -> "quiz".equals(r.id())).findFirst().orElseThrow().score());
        var game = past.stream().filter(r -> "game".equals(r.id())).findFirst().orElseThrow();
        assertEquals("LEFT_CLASS", game.reason());
        assertTrue(game.completed());
        assertEquals(40.0, game.score());
        assertEquals(1, game.passedStages());
        assertEquals(2, game.totalStages());

        db.update("UPDATE classroom_departures SET allowed=true WHERE user_id='student' AND class_id='room'");
        lifecycle.checkReentry("room","student");
        db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES ('back','room','student')");
        var student = results.load("room","student").students().getFirst();
        assertEquals(80.0, student.quizAverage());
        assertEquals(40.0, student.practiceAverage());
        assertTrue(student.results().stream().noneMatch(ClassroomResults.Result::canPlay));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM quiz_attempts WHERE user_id='student'", Integer.class));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM accepted_attempts WHERE user_id='student'", Integer.class));
    }
}
