package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class LearningLogRepository {
  private final JdbcTemplate db;
  public LearningLogRepository(JdbcTemplate db) { this.db = db; }

  public java.util.List<java.util.Map<String,Object>> findUpload(Object... args) {
    return db.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE", args);
  }

  public java.util.List<java.util.Map<String,Object>> findUpload2(Object... args) {
    return db.queryForList("SELECT user_id,input_json,assignment_id,difficulty FROM bubble_challenges WHERE id=?", args);
  }

  public java.util.List<java.util.Map<String,Object>> findUpload3(Object... args) {
    return db.queryForList("SELECT metadata,status,event_count FROM learning_attempts WHERE user_id=? AND client_attempt_id=?", args);
  }

  public java.util.List<java.util.Map<String,Object>> findUpload4(Object... args) {
    return db.queryForList("SELECT response_json,context_json FROM adaptive_recommendations WHERE id=? AND user_id=?", args);
  }

  public java.util.List<java.util.Map<String,Object>> findUpload5(Object... args) {
    return db.queryForList("SELECT a.lesson_ids FROM assignments a JOIN enrollments e ON e.class_id=a.class_id WHERE a.id=? AND e.user_id=? AND a.status='Active'", args);
  }

  public <T> java.util.List<T> findUpload6(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT raw_event FROM learning_interactions WHERE user_id=? AND client_attempt_id=? ORDER BY sequence_no", mapper, args);
  }

  public int updateUpload(Object... args) {
    return db.update("INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,status) VALUES (?,?,?,?,?,'in_progress')", args);
  }

  public int updateUpload2(Object... args) {
    return db.update("INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation) VALUES (?,?,?,?,?,?,?,?)", args);
  }

  public int updateUpload3(Object... args) {
    return db.update("UPDATE learning_attempts SET status=?,event_count=?,updated_at=CURRENT_TIMESTAMP WHERE user_id=? AND client_attempt_id=?", args);
  }

  public java.util.Map<String,Object> findUpload7(String uid, String aid) {
    return db.queryForMap("SELECT status,event_count FROM learning_attempts WHERE user_id=? AND client_attempt_id=?", uid, aid);
  }

  public <T> java.util.List<T> findRead(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM learning_attempts WHERE user_id=? AND client_attempt_id=?", mapper, args);
  }

  public <T> java.util.List<T> findRead2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT raw_event,evaluation,received_at FROM learning_interactions WHERE user_id=? AND client_attempt_id=? ORDER BY sequence_no", mapper, args);
  }
}
