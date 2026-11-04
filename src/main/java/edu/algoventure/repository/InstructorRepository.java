package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class InstructorRepository {
  private final JdbcTemplate db;
  public InstructorRepository(JdbcTemplate db) { this.db = db; }

  public <T> java.util.List<T> findPractice(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id FROM assignments WHERE class_id=?", mapper, args);
  }

  public <T> java.util.List<T> findPractice2(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT u.id,u.name FROM enrollments e JOIN app_users u ON u.id=e.user_id WHERE e.class_id=? ORDER BY u.name,u.id", mapper, args);
  }

  public java.util.List<java.util.Map<String,Object>> findPractice3(Object... args) {
    return db.queryForList("SELECT client_attempt_id,metadata,status FROM learning_attempts WHERE user_id=? ORDER BY received_at", args);
  }

  public java.util.List<java.util.Map<String,Object>> findPractice4(Object... args) {
    return db.queryForList("SELECT evaluation FROM learning_interactions WHERE user_id=? AND client_attempt_id=? AND kind='move'", args);
  }

  public int updateDeleteMaterial(Object... args) {
    return db.update("DELETE FROM materials WHERE id=? AND class_id=?", args);
  }

  public <T> java.util.List<T> findMaterials(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT id,class_id,title,description,filename,size,type,uploaded_at FROM materials"
                + " WHERE class_id=? ORDER BY uploaded_at DESC", mapper, args);
  }

  public int updateUpload(Object... args) {
    return db.update("INSERT INTO materials(id,class_id,title,description,filename,size,type,content) VALUES"
                + " (?,?,?,?,?,?,?,?)", args);
  }

  public <T> java.util.List<T> findUpload(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM materials WHERE id=?", mapper, args);
  }

  public <T> java.util.List<T> findDownload(org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
    return db.query("SELECT * FROM materials WHERE id=? AND class_id=?", mapper, args);
  }

  public <T> T findDeleteMaterial(Class<T> type, Object... args) {
    return db.queryForObject("SELECT COUNT(*) FROM quiz_materials WHERE material_id=?", type, args);
  }
}
