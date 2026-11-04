package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class PortalRepository {
  private final JdbcTemplate db;
  public PortalRepository(JdbcTemplate db) { this.db = db; }

  public int updateAudit(Object... args) {
    return db.update("INSERT INTO audit_events(id,actor_id,action) VALUES (?,?,?)", args);
  }

  public <T> java.util.List<T> findOwnedClass(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM classrooms WHERE id=? AND instructor_id=? FOR UPDATE", mapper, args);
  }

  public <T> java.util.List<T> findQuiz(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT material_id FROM quiz_materials WHERE quiz_id=?", mapper, args);
  }

  public <T> java.util.List<T> findState(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM classrooms WHERE instructor_id=? ORDER BY created_at", mapper, args);
  }

  public <T> java.util.List<T> findState2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT a.* FROM assignments a JOIN classrooms c ON c.id=a.class_id WHERE"
                + " c.instructor_id=? ORDER BY a.title", mapper, args);
  }

  public <T> java.util.List<T> findState3(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT q.* FROM quizzes q JOIN classrooms c ON c.id=q.class_id WHERE c.instructor_id=?"
                + " ORDER BY q.created_at", mapper, args);
  }

  public <T> java.util.List<T> findState4(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT e.id,e.class_id,e.user_id,u.name,u.email FROM enrollments e JOIN app_users u ON"
                + " u.id=e.user_id JOIN classrooms c ON c.id=e.class_id WHERE c.instructor_id=?"
                + " ORDER BY u.name", mapper, args);
  }

  public <T> java.util.List<T> findStudent(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT q.id,MAX(a.score) AS best FROM quizzes q JOIN quiz_attempts a ON a.quiz_id=q.id WHERE q.class_id=? AND a.user_id=? GROUP BY q.id", mapper, args);
  }

  public <T> java.util.List<T> findStudent2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM assignments WHERE class_id=? AND status='Active'", mapper, args);
  }

  public <T> java.util.List<T> findStudent3(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT lesson_id FROM assignment_completions WHERE assignment_id=? AND user_id=?", mapper, args);
  }

  public <T> T findSaveClass(Class<T> type, Object... args) {
    return db.queryForObject("SELECT (SELECT COUNT(*) FROM assignments WHERE class_id=?) + (SELECT COUNT(*)"
                      + " FROM quizzes WHERE class_id=?)", type, args);
  }

  public int updateSaveClass(Object... args) {
    return db.update("UPDATE classrooms SET name=?,name_key=?,description=?,topic_id=?,level=? WHERE id=?", args);
  }

  public int updateSaveClass2(Object... args) {
    return db.update("INSERT INTO classrooms(id,instructor_id,name,name_key,description,topic_id,level,invite_code) VALUES"
              + " (?,?,?,?,?,?,?,?)", args);
  }

  public <T> java.util.List<T> findLearnerAssignment(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT a.* FROM assignments a JOIN enrollments e ON e.class_id=a.class_id WHERE a.id=? AND e.user_id=? AND a.status='Active'", mapper, args);
  }

  public <T> java.util.List<T> findSaveAssignment(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM assignments WHERE id=? AND class_id=?", mapper, args);
  }

  public int updateSaveAssignment(Object... args) {
    return db.update("UPDATE assignments SET title=?,description=?,status=?,due=?,lesson_ids=?,lesson_configs=? WHERE id=?", args);
  }

  public int updateSaveAssignment2(Object... args) {
    return db.update("INSERT INTO assignments(id,class_id,title,description,status,due,lesson_ids,lesson_configs) VALUES"
              + " (?,?,?,?,?,?,?,?)", args);
  }

  public <T> java.util.List<T> findSaveAssignment2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM assignments WHERE id=?", mapper, args);
  }

  public <T> T findValidateQuiz(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM materials WHERE id=? AND class_id=?", type, args);
  }

  public <T> java.util.List<T> findSaveQuiz(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM quizzes WHERE id=? AND class_id=?", mapper, args);
  }

  public int updateSaveQuiz(Object... args) {
    return db.update("UPDATE quizzes SET"
              + " title=?,description=?,status=?,due=?,questions=?,updated_at=CURRENT_TIMESTAMP"
              + " WHERE id=?", args);
  }

  public int updateSaveQuiz2(Object... args) {
    return db.update("DELETE FROM quiz_materials WHERE quiz_id=?", args);
  }

  public int updateSaveQuiz3(Object... args) {
    return db.update("INSERT INTO quizzes(id,class_id,title,description,status,due,questions) VALUES"
              + " (?,?,?,?,?,?,?)", args);
  }

  public int updateSaveQuiz4(Object... args) {
    return db.update("INSERT INTO quiz_materials(quiz_id,material_id) VALUES (?,?)", args);
  }

  public <T> java.util.List<T> findSaveQuiz2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM quizzes WHERE id=?", mapper, args);
  }

  public <T> java.util.List<T> findRemoveQuiz(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT class_id FROM quizzes WHERE id=?", mapper, args);
  }

  public int updateRemoveQuiz(Object... args) {
    return db.update("DELETE FROM quizzes WHERE id=? AND status='Draft'", args);
  }
}
