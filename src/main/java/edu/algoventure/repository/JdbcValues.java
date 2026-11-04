package edu.algoventure.repository;

import java.sql.ResultSet;
import java.sql.SQLException;

/** Shared JDBC column conversion; never depends on service or HTTP classes. */
public final class JdbcValues {
  private JdbcValues() {}
  public static String timestamp(ResultSet row, String column) throws SQLException {
    return row.getObject(column, java.time.OffsetDateTime.class).toInstant().toString();
  }
}
