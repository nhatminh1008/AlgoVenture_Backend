package edu.algoventure.repository;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Account;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
  private final JdbcTemplate db;

  public UserRepository(JdbcTemplate db) {
    this.db = db;
  }



  public Account byEmail(String email) {
    return db
        .query(
            "SELECT * FROM app_users WHERE email=?",
            (r, n) ->
                new Account(
                    r.getString("id"),
                    r.getString("email"),
                    r.getString("name"),
                    r.getString("role"),
                    r.getString("status"),
                    JdbcValues.timestamp(r, "joined")),
            email.toLowerCase(Locale.ROOT))
        .stream()
        .findFirst()
        .orElseThrow(ApiException::missing);
  }

  public Account byId(String id) {
    String email =
        db.query("SELECT email FROM app_users WHERE id=?", (r, n) -> r.getString(1), id).stream()
            .findFirst()
            .orElseThrow(ApiException::missing);
    return byEmail(email);
  }

  public String passwordHash(String id) {
    return db.queryForObject("SELECT password_hash FROM app_users WHERE id=?", String.class, id);
  }
}
