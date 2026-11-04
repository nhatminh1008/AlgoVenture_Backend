package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class LearnerRepository {
  private final JdbcTemplate db;
  public LearnerRepository(JdbcTemplate db) { this.db = db; }

  public java.util.List<java.util.Map<String,Object>> findUser(Object... args) {
    return db.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE", args);
  }

  public <T> T findEnrolled(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM enrollments WHERE user_id=? AND class_id=?", type, args);
  }

  public <T> T findClassroom(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.queryForObject("SELECT c.*,u.name AS teacher FROM classrooms c JOIN app_users u ON u.id=c.instructor_id WHERE c.id=?", mapper, args);
  }

  public <T> java.util.List<T> findClasses(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT class_id FROM enrollments WHERE user_id=? ORDER BY class_id", mapper, args);
  }

  public <T> java.util.List<T> findJoin(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id FROM classrooms WHERE invite_code=?", mapper, args);
  }

  public <T> T findJoin2(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM enrollments WHERE user_id=? AND class_id=?", type, args);
  }

  public int updateJoin(Object... args) {
    return db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", args);
  }

  public int updateLeave(Object... args) {
    return db.update("DELETE FROM enrollments WHERE user_id=? AND class_id=?", args);
  }

  public <T> java.util.List<T> findItem(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM quizzes WHERE id=? AND status='Published'", mapper, args);
  }

  public <T> java.util.List<T> findItem2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM assignments WHERE id=? AND status='Active'", mapper, args);
  }

  public <T> java.util.List<T> findAssignments(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM quizzes WHERE class_id=? AND status='Published' ORDER BY created_at", mapper, args);
  }

  public <T> java.util.List<T> findAssignments2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM assignments WHERE class_id=? AND status='Active' ORDER BY title", mapper, args);
  }

  public <T> java.util.List<T> findAssignments3(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT lesson_id FROM assignment_completions WHERE assignment_id=? AND user_id=?", mapper, args);
  }

  public <T> T findAssignment(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM quiz_attempts WHERE user_id=? AND quiz_id=?", type, args);
  }

  public <T> java.util.List<T> findAssignment2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT lesson_id FROM assignment_completions WHERE assignment_id=? AND user_id=?", mapper, args);
  }

  public <T> java.util.List<T> findSubmit(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT quiz_id,result FROM quiz_attempts WHERE user_id=? AND client_id=?", mapper, args);
  }

  public int updateSubmit(Object... args) {
    return db.update("INSERT INTO quiz_attempts(id,user_id,quiz_id,client_id,result,score) VALUES (?,?,?,?,?,?)", args);
  }

  public <T> java.util.List<T> findAttempts(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT result FROM quiz_attempts WHERE user_id=? AND quiz_id=? ORDER BY submitted_at DESC,id DESC", mapper, args);
  }
}
