package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.dto.request.UpdateGameProfileRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.enums.Avatar;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AuthService;
import edu.algoventure.service.GameService;
import edu.algoventure.service.LearnerProfileService;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@Import(AccountGameProfileIntegrationTest.SqlConfiguration.class)
class AccountGameProfileIntegrationTest {
  @Autowired AccountRepository accounts;
  @Autowired AccountService users;
  @Autowired LearnerProfileService profiles;
  @Autowired AuthService auth;
  @Autowired GameService game;
  @Autowired PasswordEncoder passwords;
  @Autowired EntityManager entityManager;
  @Autowired SqlCapture sql;

  @Test void authenticationKeepsProfileAbsentUntilGameAccessAndInitializationIsIdempotent() {
    String id = create("Full account name longer than twenty four");
    var user = users.byId(id);
    var principal = principal(user.email());
    users.authenticate(user.email(), "Learner@Test123");
    assertNull(auth.profile(principal).getDisplayName());
    assertTrue(accounts.findGameProfile(id).isEmpty());

    var first = game.state(principal).getProfile();
    assertEquals(user.name().substring(0, 24), first.getName());
    assertEquals("fox", first.getAvatar());
    var initialized = accounts.findGameProfile(id).orElseThrow();
    assertNotNull(initialized.getGameId());
    profiles.ensureProfile(id, "Another account name");
    var again = accounts.findGameProfile(id).orElseThrow();
    assertEquals(initialized.getGameId(), again.getGameId());
    assertEquals(initialized.getDisplayName(), again.getDisplayName());
    assertEquals(user.joined(), game.state(principal).getProfile().getJoinedAt());
  }

  @Test void accountEditsPreserveIndependentGameNameImageAvatarAndIdentity() {
    String id = create("Legal account name");
    var original = users.byId(id);
    var principal = principal(original.email());
    String image = "data:image/png;base64," + "A".repeat(32_000);
    game.profile(principal, new UpdateGameProfileRequest("Game name", Avatar.BUTA, image));
    long gameId = accounts.findGameProfile(id).orElseThrow().getGameId();

    var personal = UpdatePersonalProfileRequest.builder().email(original.email()).name("Changed legal name").build();
    var updated = auth.updateProfile(principal, personal);
    assertEquals("Changed legal name", updated.name());
    assertEquals("Game name", updated.getDisplayName());
    personal.setDisplayName("Changed game name");
    auth.updateProfile(principal, personal);
    var profile = accounts.findGameProfile(id).orElseThrow();
    assertEquals(gameId, profile.getGameId());
    assertEquals("Changed game name", profile.getDisplayName());
    assertEquals("buta", profile.getAvatar());
    assertEquals(image, profile.getAvatarImage());
    assertEquals(original.joined(), users.byId(id).joined());
    assertEquals("Changed legal name", users.byId(id).name());
  }

  @Test void authenticationAndAccountListsNeverSelectAvatarImageAndLeaderboardRequiresInitializedProfile() {
    String active = create("Visible player"), untouched = create("Never opened game");
    profiles.ensureProfile(active, "Visible player");
    accounts.updateGameProfile(active, "Visible player", "fox", "data:image/png;base64," + "A".repeat(32_000));
    entityManager.flush();
    entityManager.clear();
    sql.clear();
    var user = users.byId(active);
    users.authenticate(user.email(), "Learner@Test123");
    users.all();
    auth.profile(principal(user.email()));
    var accountSelects = sql.statements().stream().map(String::toLowerCase)
        .filter(statement -> statement.contains("from app_users")).toList();
    assertFalse(accountSelects.isEmpty());
    assertTrue(accountSelects.stream().noneMatch(statement -> statement.contains("avatar_image")),
        "Authentication and account lists must not fetch image data");
    var visible = accounts.findActiveGameProfiles(UserRole.LEARNER.code(), UserStatus.ACTIVE.code());
    assertTrue(visible.stream().anyMatch(profile -> profile.getUserId().equals(active)));
    assertTrue(visible.stream().noneMatch(profile -> profile.getUserId().equals(untouched)));
  }

  private String create(String name) {
    String id = UUID.randomUUID().toString();
    users.create(id, "profile-" + id + "@example.test", name, passwords.encode("Learner@Test123"),
        UserRole.LEARNER, UserStatus.ACTIVE);
    return id;
  }

  private static UsernamePasswordAuthenticationToken principal(String email) {
    return UsernamePasswordAuthenticationToken.authenticated(email, null, List.of());
  }

  static final class SqlCapture implements StatementInspector {
    private final ThreadLocal<List<String>> captured = ThreadLocal.withInitial(ArrayList::new);
    @Override public String inspect(String statement) { captured.get().add(statement); return statement; }
    void clear() { captured.get().clear(); }
    List<String> statements() { return List.copyOf(captured.get()); }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class SqlConfiguration {
    @Bean SqlCapture accountProfileSqlCapture() { return new SqlCapture(); }
    @Bean HibernatePropertiesCustomizer accountProfileSqlInspector(SqlCapture capture) {
      return properties -> properties.put("hibernate.session_factory.statement_inspector", capture);
    }
  }
}
