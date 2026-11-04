package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class GameRepository {
  private final JdbcTemplate db;
  public GameRepository(JdbcTemplate db) { this.db = db; }

  public <T> java.util.List<T> findState(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id,status,config FROM algorithms WHERE status<>'Retired'", mapper, args);
  }

  public <T> T findState2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.queryForObject("SELECT p.*,u.joined FROM learner_profiles p JOIN app_users u ON u.id=p.user_id WHERE p.user_id=?", mapper, args);
  }

  public <T> java.util.List<T> findState3(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT lesson_id,completed_at FROM practice_events WHERE user_id=? ORDER BY completed_at DESC,id DESC LIMIT 50", mapper, args);
  }

  public <T> java.util.List<T> findState4(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT completed_at FROM practice_events WHERE user_id=? ORDER BY completed_at", mapper, args);
  }

  public java.util.List<java.util.Map<String,Object>> findState5(Object... args) {
    return db.queryForList("SELECT lesson_id,stage FROM lesson_completions WHERE user_id=? ORDER BY lesson_id,stage", args);
  }

  public int updateProfile(Object... args) {
    return db.update("UPDATE learner_profiles SET display_name=?,avatar=?,avatar_image=? WHERE user_id=?", args);
  }

  public <T> T findIssueBubbleChallenge(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM algorithms WHERE id='bubble' AND status='Published'", type, args);
  }

  public int updateIssueBubbleChallenge(Object... args) {
    return db.update("INSERT INTO bubble_challenges(id,user_id,input_json,assignment_id,difficulty) VALUES (?,?,?,?,?)", args);
  }

  public java.util.List<java.util.Map<String,Object>> findComplete(Object... args) {
    return db.queryForList("SELECT config FROM algorithms WHERE id=? AND status='Published'", args);
  }

  public <T> T findComplete2(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=? AND lesson_id=?", type, args);
  }

  public int updateComplete(Object... args) {
    return db.update("INSERT INTO assignment_completions(assignment_id,user_id,lesson_id) VALUES (?,?,?)", args);
  }

  public java.util.List<java.util.Map<String,Object>> findComplete3(Object... args) {
    return db.queryForList("SELECT lesson_id,stage FROM practice_events WHERE user_id=? AND client_id=?", args);
  }

  public java.util.List<java.util.Map<String,Object>> findComplete4(Object... args) {
    return db.queryForList("SELECT config FROM algorithms WHERE id=? AND status='Published'", args);
  }

  public <T> T findComplete5(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM lesson_completions WHERE user_id=? AND lesson_id=? AND stage=?", type, args);
  }

  public int updateComplete2(Object... args) {
    return db.update("INSERT INTO practice_events(id,user_id,client_id,lesson_id,stage) VALUES (?,?,?,?,?)", args);
  }

  public <T> T findComplete6(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM lesson_completions WHERE user_id=? AND lesson_id=? AND stage=?", type, args);
  }

  public int updateComplete3(Object... args) {
    return db.update("INSERT INTO lesson_completions(id,user_id,lesson_id,stage) VALUES (?,?,?,?)", args);
  }

  public <T> java.util.List<T> findComplete7(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT a.* FROM assignments a JOIN enrollments e ON e.class_id=a.class_id WHERE e.user_id=? AND a.status='Active'", mapper, args);
  }

  public <T> T findComplete8(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM assignment_completions WHERE assignment_id=? AND user_id=? AND lesson_id=?", type, args);
  }

  public int updateComplete4(Object... args) {
    return db.update("INSERT INTO assignment_completions(assignment_id,user_id,lesson_id) VALUES (?,?,?)", args);
  }

  public java.util.List<java.util.Map<String,Object>> findVerifyAssignedBubble(Object... args) {
    return db.queryForList("SELECT c.assignment_id FROM bubble_challenges c JOIN learning_attempts a ON a.client_attempt_id=c.id AND a.user_id=c.user_id WHERE c.id=? AND c.user_id=? AND a.status='completed'", args);
  }

  public java.util.List<java.util.Map<String,Object>> findVerifyBubbleCompletion(Object... args) {
    return db.queryForList("SELECT a.metadata,c.input_json,c.assignment_id FROM learning_attempts a JOIN bubble_challenges c ON c.id=a.client_attempt_id AND c.user_id=a.user_id WHERE a.user_id=? AND a.client_attempt_id=? AND a.lesson_id='bubble' AND a.status='completed'", args);
  }

  public <T> T findVerifyBubbleCompletion2(Class<T> type, Object... args) {
    return db.queryForObject("SELECT lesson_configs FROM assignments WHERE id=?", type, args);
  }

  public <T> T findVerifyBubbleCompletion3(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM learning_interactions WHERE user_id=? AND client_attempt_id=? AND kind='move'", type, args);
  }

  public <T> java.util.List<T> findCurriculum(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id,name,status,config FROM algorithms WHERE status<>'Retired' ORDER BY id", mapper, args);
  }

  public <T> java.util.List<T> findCurriculum2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id,enabled FROM feature_toggles", mapper, args);
  }

  public <T> java.util.List<T> findLeaderboard(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT p.*,u.id AS account_id FROM learner_profiles p JOIN app_users u ON u.id=p.user_id WHERE u.role='learner' AND u.status='Active'", mapper, args);
  }

  public <T> java.util.List<T> findLeaderboard2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT lesson_id,CASE WHEN lesson_id LIKE 'linked-%' THEN MAX(completed_at) ELSE MIN(completed_at) END AS first_at FROM lesson_completions WHERE user_id=? GROUP BY lesson_id HAVING lesson_id NOT LIKE 'linked-%' OR COUNT(DISTINCT stage)=3", mapper, args);
  }

  public <T> java.util.List<T> findLeaderboardEnabled(Class<T> type, Object... args) {
    return db.queryForList("SELECT enabled FROM feature_toggles WHERE id='leaderboard'", type, args);
  }
}
