package edu.algoventure.config;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

/**
 * Local-only convenience: IDE Run prepares a fresh checkout and starts its PostgreSQL cluster.
 */
public final class LocalPostgresStartup
        implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {
    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        var env = event.getEnvironment();
        new LocalDevelopmentBootstrap().prepare(env);
        if (!env.getProperty("app.local-postgres.enabled", Boolean.class, false)) return;
        String url = env.getRequiredProperty("spring.datasource.url");
        var match = Pattern
                .compile("jdbc:postgresql://127\\.0\\.0\\.1:(\\d+)/[a-zA-Z0-9_]+")
                .matcher(url);
        if (!match.matches()) {
            throw new IllegalStateException("Local PostgreSQL startup requires a 127.0.0.1 JDBC URL.");
        }
        int port = Integer.parseInt(match.group(1));
        if (isListening(port)) return;
        // Start only an existing, explicitly configured local cluster; never initialize or reset data.
        Path data = Path.of(env.getRequiredProperty("app.local-postgres.data-directory"))
                .toAbsolutePath().normalize();
        Path executable = Path.of(env.getRequiredProperty("app.local-postgres.pg-ctl"))
                .toAbsolutePath().normalize();
        if (!Files.isRegularFile(data.resolve("PG_VERSION")) || !Files.isRegularFile(executable)) {
            throw new IllegalStateException("Configured local PostgreSQL executable or initialized data directory is missing.");
        }
        Path log = Path.of(".runtime", "postgres-startup.log").toAbsolutePath();
        try {
            Files.createDirectories(log.getParent());
            var process = new ProcessBuilder(executable.toString(), "-D", data.toString(),
                    "-l", log.resolveSibling("postgres.log").toString(), "-o", "-h 127.0.0.1 -p " + port, "-w", "start")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
            if (!process.waitFor(35, TimeUnit.SECONDS)) {
                process.destroy();
                throw new IllegalStateException("Local PostgreSQL startup timed out; see " + log);
            }
            // Some Windows pg_ctl builds report a non-zero exit even when the server
            // has started. Check readiness, as the PowerShell bootstrap does, instead
            // of making IDE Run fail while its database is already accepting connections.
            for (int attempt = 0; attempt < 20; attempt++) {
                if (isListening(port)) return;
                TimeUnit.MILLISECONDS.sleep(100);
            }
            throw new IllegalStateException("Local PostgreSQL is not listening on port " + port
                    + " (pg_ctl exit " + process.exitValue() + "); see " + log);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Local PostgreSQL startup interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not start local PostgreSQL", ex);
        }
    }

    private static boolean isListening(int port) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (IOException unavailable) {
            return false;
        }
    }
}
