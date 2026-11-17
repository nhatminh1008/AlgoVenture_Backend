package edu.algoventure.config;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.origin.OriginLookup;
import org.springframework.boot.origin.OriginTrackedResource;
import org.springframework.boot.origin.TextResourceOrigin;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.ResourcePropertySource;

/**
 * First-run convenience for a Windows source checkout, never for a deployed application.
 */
final class LocalDevelopmentBootstrap {
    private static final String GENERATED_SOURCE = "algoventureGeneratedLocalConfig";
    private static final String CONFIG_FILE = ".runtime/application-local.properties";
    private static final String SHARED_ENVIRONMENT = "shared-environment.properties";

    void prepare(ConfigurableEnvironment environment) {
        Path project = Path.of("").toAbsolutePath().normalize();
        if (!shouldPrepare(environment, project, System.getProperty("os.name", ""))) return;
        Path runtime = project.resolve(".runtime");
        try {
            Files.createDirectories(runtime);
            try (var channel = FileChannel.open(runtime.resolve("bootstrap.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) {
                    throw new IllegalStateException("Another Backend launch is preparing this checkout. "
                            + "Wait for it to finish before running again.");
                }
                // A second launch may have finished preparing while Spring was loading ConfigData.
                if (!Files.isRegularFile(project.resolve(CONFIG_FILE))) runPreparation(project);
                loadGeneratedConfiguration(environment, project);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Could not prepare local Backend configuration. "
                    + "Check write access to " + runtime + " and the bootstrap output above.", ex);
        }
    }

    static boolean shouldPrepare(ConfigurableEnvironment environment, Path project, String osName) {
        if (!osName.startsWith("Windows")
                || !environment.getProperty("app.dev-bootstrap.enabled", Boolean.class, true)
                || Files.exists(project.resolve(CONFIG_FILE))
                || !Files.isRegularFile(project.resolve("pom.xml"))
                || !Files.isRegularFile(project.resolve("src/main/java/edu/algoventure/AlgoVentureApplication.java"))
                || !Files.isRegularFile(project.resolve("scripts/start-backend.ps1"))) return false;

        String[] profiles = environment.getActiveProfiles().length == 0
                ? environment.getDefaultProfiles() : environment.getActiveProfiles();
        if (Arrays.stream(profiles).anyMatch(profile -> !Arrays.asList("default", "local", "dev").contains(profile))) {
            return false;
        }

        boolean foundDefaults = false;
        for (PropertySource<?> source : environment.getPropertySources()) {
            // Spring's aggregate would make the packaged default datasource appear explicit.
            if ("configurationProperties".equals(source.getName())) continue;
            if (isPackagedProperty(source, "spring.config.import", SHARED_ENVIRONMENT)
                    && "optional:file:./.env[.properties]".equals(source.getProperty("spring.config.import"))) {
                continue;
            }
            if (isPackagedDefaults(source)) {
                if (!hasDefaultDatabaseSettings(source)) return false;
                foundDefaults = true;
                continue;
            }
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String property : enumerable.getPropertyNames()) {
                    String name = property.replace(".", "").replace("-", "").replace("_", "")
                            .toLowerCase(Locale.ROOT);
                    if (name.startsWith("springdatasource") || name.equals("dburl") || name.equals("dbuser")
                            || name.equals("dbpassword") || name.equals("springconfigimport")
                            || name.equals("springconfiglocation") || name.equals("springconfigadditionallocation")
                            || name.equals("springconfigname") || name.startsWith("applocalpostgres")) return false;
                }
            } else if (source.containsProperty("spring.datasource.url")
                    || source.containsProperty("spring.datasource.password")) {
                // Be conservative with custom property sources whose contents cannot be enumerated.
                return false;
            }
        }
        return foundDefaults;
    }

    private static boolean isPackagedDefaults(PropertySource<?> source) {
        return isPackagedProperty(source, "spring.datasource.url", "application.properties");
    }

    private static boolean isPackagedProperty(PropertySource<?> source, String property, String resourcePath) {
        var origin = OriginLookup.getOrigin(source, property);
        if (!(origin instanceof TextResourceOrigin text)) return false;
        var resource = text.getResource();
        while (resource instanceof OriginTrackedResource tracked) resource = tracked.getResource();
        return resource instanceof ClassPathResource classpath
                && resourcePath.equals(classpath.getPath());
    }

    private static boolean hasDefaultDatabaseSettings(PropertySource<?> source) {
        if (!"${DB_URL:jdbc:postgresql://127.0.0.1:55433/algoventure}".equals(source.getProperty("spring.datasource.url"))
                || !"${DB_USER:algoventure}".equals(source.getProperty("spring.datasource.username"))
                || !"${DB_PASSWORD}".equals(source.getProperty("spring.datasource.password"))
                || !("optional:file:./" + CONFIG_FILE + ",classpath:" + SHARED_ENVIRONMENT)
                        .equals(source.getProperty("spring.config.import"))) {
            return false;
        }
        if (source instanceof EnumerablePropertySource<?> enumerable) {
            for (String name : enumerable.getPropertyNames()) {
                String normalized = name.replace(".", "").replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
                if (normalized.equals("dburl") || normalized.equals("dbuser") || normalized.equals("dbpassword")
                        || normalized.equals("springconfiglocation") || normalized.equals("springconfigadditionallocation")
                        || normalized.equals("springconfigname") || normalized.startsWith("applocalpostgres")
                        || (name.startsWith("spring.datasource.") && !Arrays.asList("spring.datasource.url",
                        "spring.datasource.username", "spring.datasource.password").contains(name))) return false;
            }
        }
        return true;
    }

    static void loadGeneratedConfiguration(ConfigurableEnvironment environment, Path project) throws IOException {
        var generated = new ResourcePropertySource(GENERATED_SOURCE,
                new FileSystemResource(project.resolve(CONFIG_FILE)));
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (isPackagedDefaults(source)) {
                // Preserve command-line, JVM, environment and profile overrides above repo defaults.
                environment.getPropertySources().addBefore(source.getName(), generated);
                return;
            }
        }
        throw new IllegalStateException("Backend defaults were not loaded; local configuration was not applied.");
    }

    private static void runPreparation(Path project) throws IOException {
        String systemRoot = System.getenv("SystemRoot");
        String powershell = systemRoot == null ? "powershell.exe"
                : Path.of(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString();
        System.out.println("Preparing this checkout's local PostgreSQL and configuration for the first Run...");
        var builder = new ProcessBuilder(powershell, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                "-File", project.resolve("scripts/start-backend.ps1").toString(), "-PrepareOnly", "-AutoSelectDatabasePort")
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT);
        // The IDE's selected JDK is authoritative even when the OS still has a stale JAVA_HOME.
        builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        var process = builder.start();
        process.getOutputStream().close();
        try {
            if (!process.waitFor(180, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("Local PostgreSQL preparation timed out. Check .runtime logs before running again.");
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(project.resolve(CONFIG_FILE))) {
                throw new IllegalStateException("Automatic local setup failed. Install a full JDK 21 and PostgreSQL 18 "
                        + "server/command-line tools, or set POSTGRES_BIN to PostgreSQL's bin folder. "
                        + "See the specific preparation error above and README.md.");
            }
        } catch (InterruptedException ex) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Local Backend setup was interrupted; run again to resume preparation.", ex);
        }
    }
}
