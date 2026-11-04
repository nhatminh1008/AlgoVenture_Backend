package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class AdminRepository {
  private final JdbcTemplate db;
  public AdminRepository(JdbcTemplate db) { this.db = db; }

  public java.util.List<java.util.Map<String,Object>> findUpdateUser(Object... args) {
    return db.queryForList("SELECT id FROM app_users WHERE role='admin' ORDER BY id FOR UPDATE", args);
  }

  public java.util.List<java.util.Map<String,Object>> findConfigure(Object... args) {
    return db.queryForList("SELECT id,config FROM algorithms WHERE status<>'Retired' ORDER BY id FOR UPDATE", args);
  }

  public int updateToggle(Object... args) {
    return db.update("UPDATE feature_toggles SET enabled=? WHERE id=?", args);
  }

  public long findCount(String table) {
    if (!java.util.Set.of("app_users", "classrooms", "assignments", "quizzes", "materials", "enrollments", "algorithms").contains(table)) throw new IllegalArgumentException("Unsupported table");
    return db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
  }

  public int updateAssignInstructor(Object... args) {
    return db.update("UPDATE classrooms SET instructor_id=? WHERE id=?", args);
  }

  public <T> T findEnroll(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM classrooms WHERE id=?", type, args);
  }

  public int updateUnenroll(Object... args) {
    return db.update("DELETE FROM enrollments WHERE class_id=? AND user_id=?", args);
  }

  public <T> java.util.List<T> findAllUsers(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM app_users ORDER BY joined DESC", mapper, args);
  }

  public int updateCreateUser(Object... args) {
    return db.update("INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES (?,?,?,?,?,?)", args);
  }

  public <T> T findUpdateUser2(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM app_users WHERE role='admin' AND status='Active'", type, args);
  }

  public <T> T findUpdateUser3(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM classrooms WHERE instructor_id=?", type, args);
  }

  public <T> T findUpdateUser4(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM enrollments WHERE user_id=?", type, args);
  }

  public int updateUpdateUser(Object... args) {
    return db.update("UPDATE app_users SET name=?,role=?,status=? WHERE id=?", args);
  }

  public <T> java.util.List<T> findAlgorithms(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM algorithms WHERE status<>'Retired' ORDER BY topic_id,name", mapper, args);
  }

  public int updateConfigure(Object... args) {
    return db.update("UPDATE algorithms SET name=?,difficulty=?,status=?,config=? WHERE id=?", args);
  }

  public <T> java.util.List<T> findFeatures(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM feature_toggles ORDER BY category,title", mapper, args);
  }

  public <T> java.util.List<T> findSettings(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM system_settings WHERE id=1", mapper, args);
  }

  public int updateSettings(Object... args) {
    return db.update("UPDATE system_settings SET platform_name=?,maintenance=? WHERE id=1", args);
  }

  public <T> java.util.List<T> findAnalytics(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT role,COUNT(*) AS total FROM app_users GROUP BY role ORDER BY role", mapper, args);
  }

  public <T> java.util.List<T> findAnalytics2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT e.action,e.created_at,u.name FROM audit_events e LEFT JOIN app_users u ON"
                    + " u.id=e.actor_id ORDER BY e.created_at DESC LIMIT 50", mapper, args);
  }

  public <T> java.util.List<T> findClasses(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM classrooms ORDER BY created_at DESC", mapper, args);
  }

  public int updateEnroll(Object... args) {
    return db.update("INSERT INTO enrollments(id,class_id,user_id) VALUES (?,?,?)", args);
  }

  public <T> java.util.List<T> findMembers(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT u.id,u.name,u.email FROM app_users u JOIN enrollments e ON e.user_id=u.id WHERE"
                + " e.class_id=? ORDER BY u.name", mapper, args);
  }
}
