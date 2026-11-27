package edu.algoventure.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.boot.origin.TextResourceOrigin;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

class LocalDevelopmentBootstrapTest {
  @TempDir Path project;

  @Test
  void onlyFreshWindowsSourceCheckoutIsEligible() throws Exception {
    var environment = environment();
    assertFalse(eligible(environment));
    createCheckout();
    assertTrue(eligible(environment));
    assertFalse(LocalDevelopmentBootstrap.shouldPrepare(environment, project, "Linux"));
    Files.createDirectories(project.resolve(".runtime"));
    Files.writeString(project.resolve(".runtime/application-local.properties"), "# existing user config");
    assertFalse(eligible(environment));
  }

  @Test
  void realSpringConfigDataIsEligibleAndLoadsGeneratedConfigInSameLaunch() throws Exception {
    createCheckout();
    var environment = loadConfigData("default");

    assertTrue(eligible(environment));
    writeGeneratedConfig();
    LocalDevelopmentBootstrap.loadGeneratedConfiguration(environment, project);
    assertEquals("jdbc:postgresql://127.0.0.1:55434/algoventure",
        environment.getProperty("spring.datasource.url"));
    assertEquals("generated-database-password", environment.getProperty("spring.datasource.password"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"default", "dev", "local", "prod"})
  void sharedDotEnvOverridesTheGeneratedDatabaseForNonTestProfiles(String profile) throws Exception {
    writeGeneratedConfig();
    Files.writeString(project.resolve(".env"), """
        DB_URL=jdbc:postgresql://example.neon.tech/shared?sslmode=require
        DB_USER=shared-role
        DB_PASSWORD=shared-database-password
        LOCAL_POSTGRES_ENABLED=false
        SEED_ENABLED=false
        """);
    var environment = loadConfigData(profile);
    assertEquals("jdbc:postgresql://example.neon.tech/shared?sslmode=require", environment.getProperty("spring.datasource.url"));
    assertEquals("shared-role", environment.getProperty("spring.datasource.username"));
    assertEquals("shared-database-password", environment.getProperty("spring.datasource.password"));
    assertEquals("false", environment.getProperty("app.local-postgres.enabled"));
    assertEquals("false", environment.getProperty("app.seed.enabled"));
  }

  @Test
  void sharedDotEnvSelectsNeonWithAnOlderLiteralPortableConfig() throws Exception {
    Files.createDirectories(project.resolve(".runtime"));
    Files.writeString(project.resolve(".runtime/application-local.properties"), """
        spring.datasource.url=jdbc:postgresql://127.0.0.1:55433/algoventure
        spring.datasource.username=portable-role
        spring.datasource.password=portable-password
        app.local-postgres.enabled=true
        """);
    Files.writeString(project.resolve(".env"), """
        DB_URL=jdbc:postgresql://example.neon.tech/shared?sslmode=require
        DB_USER=shared-role
        DB_PASSWORD=shared-database-password
        spring.datasource.url=${DB_URL}
        spring.datasource.username=${DB_USER}
        spring.datasource.password=${DB_PASSWORD}
        app.local-postgres.enabled=${LOCAL_POSTGRES_ENABLED:false}
        """);
    var environment = loadConfigData("default");
    assertEquals(environment.getProperty("DB_URL"), environment.getProperty("spring.datasource.url"));
    assertEquals("shared-role", environment.getProperty("spring.datasource.username"));
    assertEquals("shared-database-password", environment.getProperty("spring.datasource.password"));
    assertEquals("false", environment.getProperty("app.local-postgres.enabled"));
  }

  @Test
  void testProfileDoesNotReadTheSharedDotEnv() throws Exception {
    Files.writeString(project.resolve(".env"), "ALGOVENTURE_SHARED_ENV_PROBE=unexpected\n");
    var environment = loadConfigData("test");
    assertFalse(environment.containsProperty("ALGOVENTURE_SHARED_ENV_PROBE"));
  }

  private StandardEnvironment loadConfigData(String profile) {
    var environment = new StandardEnvironment();
    if (!"default".equals(profile)) environment.setActiveProfiles(profile);
    environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
    environment.getPropertySources().addFirst(new MapPropertySource("isolatedTestLocation",
        Map.of("spring.config.location", "optional:classpath:/")));
    // Load actual packaged properties through Spring's production ConfigData path while
    // keeping the developer's ignored local configuration outside this unit test.
    var resources = new DefaultResourceLoader() {
      @Override public Resource getResource(String location) {
        String normalized = location.replace('\\', '/');
        if (normalized.contains(".runtime/application-local.properties")) {
          return new FileSystemResource(project.resolve(".runtime/application-local.properties"));
        }
        if (normalized.startsWith("file:")) {
          String name = normalized.substring("file:".length());
          if (name.startsWith("./")) name = name.substring(2);
          if (name.equals(".env") || name.startsWith(".env-"))
            return new FileSystemResource(project.resolve(name));
        }
        return super.getResource(location);
      }
    };
    ConfigDataEnvironmentPostProcessor.applyTo(environment, resources, null);
    environment.getPropertySources().remove("isolatedTestLocation");

    return environment;
  }

  @ParameterizedTest
  @ValueSource(strings = {"DB_URL", "DB_USER", "DB_PASSWORD", "SPRING_DATASOURCE_URL",
      "spring.datasource.password", "spring.datasource.hikari.jdbc-url", "spring.datasource.jndi-name",
      "spring.config.import", "SPRING_CONFIG_LOCATION", "spring.config.additional-location",
      "spring.config.name", "APP_LOCAL_POSTGRES_ENABLED"})
  void explicitDatabaseOrConfigSelectionNeverCreatesLocalDatabase(String setting) throws Exception {
    createCheckout();
    var environment = environment();
    environment.getPropertySources().addFirst(new MapPropertySource("explicit", Map.of(setting, "")));
    assertFalse(eligible(environment), setting);
  }

  @ParameterizedTest
  @ValueSource(strings = {"prod", "production", "test", "staging"})
  void deploymentAndTestProfilesNeverBootstrap(String profile) throws Exception {
    createCheckout();
    var environment = environment();
    environment.setActiveProfiles(profile);
    assertFalse(eligible(environment));
    environment.setActiveProfiles();
    environment.setDefaultProfiles(profile);
    assertFalse(eligible(environment));
  }

  @ParameterizedTest
  @ValueSource(strings = {"default", "local", "dev"})
  void localProfilesCanPrepareTheirFirstRun(String profile) throws Exception {
    createCheckout();
    var environment = environment();
    environment.setActiveProfiles(profile);
    assertTrue(eligible(environment));
  }

  @Test
  void explicitOptOutIsRespected() throws Exception {
    createCheckout();
    var environment = environment();
    environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
        Map.of("app.dev-bootstrap.enabled", "false")));
    assertFalse(eligible(environment));
  }

  @Test
  void customConfigurationWithoutPackagedDefaultsIsNotBootstrapped() throws Exception {
    createCheckout();
    var environment = environment();
    environment.getPropertySources().remove("repoDefaults");
    assertFalse(eligible(environment));
  }

  @ParameterizedTest
  @ValueSource(strings = {"spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
      "spring.config.import", "spring.datasource.hikari.jdbc-url", "app.local-postgres.enabled",
      "DB_URL", "DB_USER", "DB_PASSWORD", "spring.config.location", "spring.config.additional-location", "spring.config.name"})
  void editsToPackagedDatabaseConfigurationAreNotOverridden(String setting) throws Exception {
    createCheckout();
    var environment = environment();
    var defaults = (OriginTrackedMapPropertySource) environment.getPropertySources().get("repoDefaults");
    var edited = new HashMap<String, Object>(defaults.getSource());
    edited.put(setting, OriginTrackedValue.of("custom-setting", new TextResourceOrigin(
        new ClassPathResource("application.properties"), new TextResourceOrigin.Location(0, 0))));
    environment.getPropertySources().replace("repoDefaults", new OriginTrackedMapPropertySource("repoDefaults", edited));
    assertFalse(eligible(environment));
  }

  @Test
  void generatedConfigurationLoadsInFirstLaunchBelowExplicitOverrides() throws Exception {
    var environment = environment();
    environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("environment",
        Map.of("APP_SEED_ADMIN_PASSWORD", "chosen-by-user", "SEED_ENABLED", "false")));
    environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
        Map.of("app.seed.instructor-password", "chosen-on-command-line")));
    writeGeneratedConfig();

    LocalDevelopmentBootstrap.loadGeneratedConfiguration(environment, project);

    assertEquals("jdbc:postgresql://127.0.0.1:55434/algoventure",
        environment.getProperty("spring.datasource.url"));
    assertEquals("generated-database-password", environment.getProperty("spring.datasource.password"));
    assertEquals("chosen-by-user", environment.getProperty("app.seed.admin-password"));
    assertEquals("chosen-on-command-line", environment.getProperty("app.seed.instructor-password"));
    assertEquals("false", environment.getProperty("app.seed.enabled"));
  }

  @Test
  void generatedSeedDefaultsToEnabledWithoutEnvironmentOverride() throws Exception {
    var environment = environment();
    writeGeneratedConfig();
    LocalDevelopmentBootstrap.loadGeneratedConfiguration(environment, project);
    assertEquals("true", environment.getProperty("app.seed.enabled"));
  }

  private boolean eligible(ConfigurableEnvironment environment) {
    return LocalDevelopmentBootstrap.shouldPrepare(environment, project, "Windows 11");
  }

  private void createCheckout() throws Exception {
    for (String relative : new String[] {"pom.xml", "scripts/start-backend.ps1",
        "src/main/java/edu/algoventure/AlgoVentureApplication.java"}) {
      Path file = project.resolve(relative);
      Files.createDirectories(file.getParent());
      Files.writeString(file, "test checkout marker");
    }
  }

  private void writeGeneratedConfig() throws Exception {
    Files.createDirectories(project.resolve(".runtime"));
    Files.writeString(project.resolve(".runtime/application-local.properties"), """
        DB_URL=jdbc:postgresql://127.0.0.1:55434/algoventure
        DB_USER=algoventure
        DB_PASSWORD=generated-database-password
        app.local-postgres.enabled=${LOCAL_POSTGRES_ENABLED:true}
        app.seed.enabled=${SEED_ENABLED:true}
        app.seed.admin-password=generated-admin-password
        app.seed.instructor-password=generated-instructor-password
        """);
  }

  private static StandardEnvironment environment() {
    var environment = new StandardEnvironment();
    environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
    var origin = new TextResourceOrigin(new ClassPathResource("application.properties"),
        new TextResourceOrigin.Location(0, 0));
    environment.getPropertySources().addLast(new OriginTrackedMapPropertySource("repoDefaults", Map.of(
        "spring.datasource.url", OriginTrackedValue.of("${DB_URL:jdbc:postgresql://127.0.0.1:55433/algoventure}", origin),
        "spring.datasource.username", OriginTrackedValue.of("${DB_USER:algoventure}", origin),
        "spring.datasource.password", OriginTrackedValue.of("${DB_PASSWORD}", origin),
        "spring.config.import", OriginTrackedValue.of(
            "optional:file:./.runtime/application-local.properties,classpath:shared-environment.properties", origin),
        "app.seed.enabled", OriginTrackedValue.of("${SEED_ENABLED:false}", origin))));
    return environment;
  }
}
