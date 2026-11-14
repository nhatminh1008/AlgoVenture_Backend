import java.sql.DriverManager;
import java.nio.file.Files;
import java.nio.file.Path;

/** Bootstrap the local database when a portable PostgreSQL lacks psql/createdb. */
public class EnsureDevDatabase {
  public static void main(String[] args) throws Exception {
    int port = Integer.parseInt(System.getenv().getOrDefault("DEV_DB_PORT", "55433"));
    if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid DEV_DB_PORT");
    String name = System.getenv().getOrDefault("DEV_DB_NAME", "algoventure");
    if (!name.equals("algoventure") && !name.equals("algoventure_test"))
      throw new IllegalArgumentException("Only the development and dedicated test databases may be prepared");
    String expectedDirectory = System.getenv("DEV_DB_DIRECTORY");
    if (expectedDirectory == null || expectedDirectory.isBlank())
      throw new IllegalArgumentException("DEV_DB_DIRECTORY must identify the selected portable cluster");
    try (var connection = DriverManager.getConnection(
        "jdbc:postgresql://127.0.0.1:" + port + "/postgres?connectTimeout=5&socketTimeout=10",
        "algoventure", System.getenv("DB_PASSWORD"))) {
      try (var query = connection.createStatement(); var result = query.executeQuery("SHOW data_directory")) {
        if (!result.next() || !Files.isSameFile(Path.of(expectedDirectory), Path.of(result.getString(1))))
          throw new IllegalStateException("The connection does not belong to the selected portable cluster");
      }
      try (var query = connection.prepareStatement("SELECT 1 FROM pg_database WHERE datname=?")) {
        query.setString(1, name);
        try (var result = query.executeQuery()) {
          if (!result.next()) {
            try (var create = connection.createStatement()) { create.execute("CREATE DATABASE " + name); }
          }
        }
      }
    }
    System.out.println("Local AlgoVenture database is ready.");
  }
}
