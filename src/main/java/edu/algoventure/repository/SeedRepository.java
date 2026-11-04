package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SeedRepository {
  private final JdbcTemplate db;
  public SeedRepository(JdbcTemplate db) { this.db=db; }
  public <T> T countAlgorithm(Class<T> type,Object... args) { return db.queryForObject("SELECT COUNT(*) FROM algorithms WHERE id=?",type,args); }
  public <T> T countFeature(Class<T> type,Object... args) { return db.queryForObject("SELECT COUNT(*) FROM feature_toggles WHERE id=?",type,args); }
  public <T> T countUserByEmail(Class<T> type,Object... args) { return db.queryForObject("SELECT COUNT(*) FROM app_users WHERE email=?",type,args); }
  public int insertAlgorithm(Object... args) { return db.update("INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES (?,?,?,?,?,?)",args); }
  public int insertFeature(Object... args) { return db.update("INSERT INTO feature_toggles(id,category,title,description,enabled) VALUES (?,?,?,?,?)",args); }
  public int insertUser(Object... args) { return db.update("INSERT INTO app_users(id,email,name,role,status,password_hash) VALUES (?,?,?,?,?,?)",args); }
}
