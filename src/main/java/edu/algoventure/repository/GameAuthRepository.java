package edu.algoventure.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Parameterized SQL for this domain; business rules remain in services. */
@Repository
public class GameAuthRepository {
  private final JdbcTemplate db;
  public GameAuthRepository(JdbcTemplate db) { this.db = db; }

  public int updateRegister(Object... args) {
    return db.update("INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES (?,?,?,?,'learner','Active')", args);
  }
}
