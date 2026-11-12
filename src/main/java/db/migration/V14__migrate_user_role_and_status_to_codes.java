package db.migration;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Converts persisted account role/status text to compact numeric codes. */
public class V14__migrate_user_role_and_status_to_codes extends BaseJavaMigration {
  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    try (Statement statement = connection.createStatement()) {
      boolean postgres = connection.getMetaData().getDatabaseProductName().toLowerCase().contains("postgresql");
      if (postgres) {
        statement.execute("ALTER TABLE app_users DROP CONSTRAINT IF EXISTS app_users_role_check");
        statement.execute("ALTER TABLE app_users DROP CONSTRAINT IF EXISTS app_users_status_check");
      } else {
        List<String> checkNames = new ArrayList<>();
        try (ResultSet checks = statement.executeQuery("SELECT constraint_name FROM information_schema.table_constraints WHERE UPPER(table_name)='APP_USERS' AND constraint_type='CHECK'")) {
          while (checks.next()) checkNames.add(checks.getString(1));
        }
        for (String checkName : checkNames) statement.execute("ALTER TABLE app_users DROP CONSTRAINT " + checkName);
      }
      statement.executeUpdate("UPDATE app_users SET role=CASE role WHEN 'admin' THEN '0' WHEN 'instructor' THEN '1' WHEN 'learner' THEN '2' ELSE '-1' END");
      statement.executeUpdate("UPDATE app_users SET status=CASE status WHEN 'Active' THEN '0' WHEN 'Pending' THEN '1' WHEN 'Suspended' THEN '2' WHEN 'Deactive' THEN '3' ELSE '-1' END");
      if (postgres) {
        statement.execute("ALTER TABLE app_users ALTER COLUMN role TYPE SMALLINT USING role::SMALLINT");
        statement.execute("ALTER TABLE app_users ALTER COLUMN status TYPE SMALLINT USING status::SMALLINT");
      } else {
        statement.execute("ALTER TABLE app_users ALTER COLUMN role SMALLINT");
        statement.execute("ALTER TABLE app_users ALTER COLUMN status SMALLINT");
      }
      statement.execute("ALTER TABLE app_users ADD CONSTRAINT app_users_role_check CHECK (role IN (0, 1, 2))");
      statement.execute("ALTER TABLE app_users ADD CONSTRAINT app_users_status_check CHECK (status IN (0, 1, 2, 3))");
    }
  }
}
