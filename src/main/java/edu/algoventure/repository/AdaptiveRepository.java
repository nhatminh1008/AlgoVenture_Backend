package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class AdaptiveRepository {
  private final JdbcTemplate db;
  public AdaptiveRepository(JdbcTemplate db) { this.db = db; }

  public java.util.List<java.util.Map<String,Object>> findEligible(Object... args) {
    return db.queryForList("SELECT a.lesson_ids FROM assignments a JOIN enrollments e ON e.class_id=a.class_id WHERE a.id=? AND e.user_id=? AND a.status='Active'", args);
  }

  public java.util.List<java.util.Map<String,Object>> findEligible2(Object... args) {
    return db.queryForList("SELECT config FROM algorithms WHERE id='bubble' AND status='Published'", args);
  }

  public <T> T findEligible3(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM lesson_completions WHERE user_id=? AND lesson_id=?", type, args);
  }

  public java.util.List<java.util.Map<String,Object>> findRecommend(Object... args) {
    return db.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE", args);
  }

  public java.util.List<java.util.Map<String,Object>> findRecommend2(Object... args) {
    return db.queryForList("SELECT context_json,response_json FROM adaptive_recommendations WHERE user_id=? AND client_request_id=?", args);
  }

  public java.util.List<java.util.Map<String,Object>> findRecommend3(Object... args) {
    return db.queryForList("SELECT i.evaluation FROM learning_interactions i JOIN learning_attempts a ON a.user_id=i.user_id AND a.client_attempt_id=i.client_attempt_id WHERE i.user_id=? AND i.kind='move' AND a.lesson_id='bubble' ORDER BY a.received_at DESC,a.client_attempt_id DESC,i.sequence_no DESC LIMIT 2000", args);
  }

  public int updateRecommend(Object... args) {
    return db.update("INSERT INTO adaptive_recommendations(id,user_id,client_request_id,context_json,response_json) VALUES (?,?,?,?,?)", args);
  }
}
