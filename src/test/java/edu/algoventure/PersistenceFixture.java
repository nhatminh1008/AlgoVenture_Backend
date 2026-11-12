package edu.algoventure;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;
import org.hibernate.Session;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersistenceFixture {
  @PersistenceContext
  private EntityManager entityManager;

  void update(String sql, Object... parameters) {
    entityManager.flush();
    nativeQuery(sql, parameters).executeUpdate();
    entityManager.clear();
  }

  <T> T scalar(String sql, Class<T> type, Object... parameters) {
    entityManager.flush();
    Object value = nativeQuery(sql, parameters).getSingleResult();
    if (type == Integer.class && value instanceof Number number) return type.cast(number.intValue());
    if (type == OffsetDateTime.class && value instanceof Instant instant)
      return type.cast(instant.atOffset(ZoneOffset.UTC));
    if (type == OffsetDateTime.class && value instanceof Date date)
      return type.cast(date.toInstant().atOffset(ZoneOffset.UTC));
    return type.cast(value);
  }

  void migrate(JavaMigration migration) {
    entityManager.flush();
    entityManager.unwrap(Session.class).doWork(connection -> {
      Context context = mock(Context.class);
      when(context.getConnection()).thenReturn(connection);
      try {
        migration.migrate(context);
      } catch (Exception exception) {
        throw new IllegalStateException("Fixture migration failed", exception);
      }
    });
    entityManager.clear();
  }

  private Query nativeQuery(String sql, Object[] parameters) {
    var numbered = new StringBuilder(sql.length());
    var parts = sql.split("\\?", -1);
    numbered.append(parts[0]);
    for (int index = 1; index < parts.length; index++) numbered.append('?').append(index).append(parts[index]);
    Query query = entityManager.createNativeQuery(numbered.toString());
    for (int index = 0; index < parameters.length; index++) query.setParameter(index + 1, parameters[index]);
    return query;
  }
}
