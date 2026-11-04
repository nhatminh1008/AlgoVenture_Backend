package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class SessionRepository {
  private final JdbcTemplate db;
  public SessionRepository(JdbcTemplate db) { this.db = db; }

  public java.util.List<java.util.Map<String,Object>> findProfile(Object... args) {
    return db.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE", args);
  }

  public <T> T findProfile2(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM learner_profiles WHERE user_id=?", type, args);
  }

  public int updateProfile(Object... args) {
    return db.update("INSERT INTO learner_profiles(user_id,display_name) VALUES (?,?)", args);
  }

  public <T> T findAccount(Class<T> type, Object... args) {
    return db.queryForObject("SELECT game_id FROM learner_profiles WHERE user_id=?", type, args);
  }

  public int updateIssue(Object... args) {
    return db.update("DELETE FROM learner_sessions WHERE expires_at<=CURRENT_TIMESTAMP", args);
  }

  public int updateIssue2(Object... args) {
    return db.update("INSERT INTO learner_sessions(token_hash,user_id,expires_at) VALUES (?,?,?)", args);
  }

  public <T> java.util.List<T> findVerify(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT user_id FROM learner_sessions WHERE token_hash=? AND expires_at>CURRENT_TIMESTAMP", mapper, args);
  }

  public int updateRevoke(Object... args) {
    return db.update("DELETE FROM learner_sessions WHERE token_hash=?", args);
  }
}
