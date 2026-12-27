package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.dto.request.GameplayActionRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.enums.Avatar;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.leaderboard.LeaderboardSource;
import edu.algoventure.model.AcceptedAttempt;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearnerActivityDay;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AchievementService;
import edu.algoventure.service.AuthService;
import edu.algoventure.service.GameService;
import edu.algoventure.service.GameProgressService;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.LearnerProfileService;
import edu.algoventure.service.SearchChallengeService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.data.domain.PageRequest;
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
  @Autowired GameProgressService progress;
  @Autowired GameStateService snapshots;
  @Autowired SearchChallengeService challenges;
  @Autowired AchievementService achievements;
  @Autowired LeaderboardSource leaderboard;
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

    sql.clear();
    var first = game.state(principal).getProfile();
    assertTrue(sql.statements().stream().noneMatch(s -> s.toLowerCase().contains("from algorithms ")),
        "First game access should use the prepared rules too.");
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

  @Test void initializedGameStateSharesTheReaderLockWithoutTakingAnExclusiveAccountLock() {
    String id = create("Concurrent reader");
    profiles.ensureProfile(id, "Concurrent reader");
    var auth = principal(users.byId(id).email());
    entityManager.flush();
    entityManager.clear();
    sql.clear();
    assertEquals("Concurrent reader", game.state(auth).getProfile().getName());
    var reads = sql.statements().stream().map(String::toLowerCase)
        .filter(statement -> statement.contains("from app_users")).toList();
    assertTrue(reads.stream().anyMatch(statement -> statement.contains("for share")), reads::toString);
    assertTrue(reads.stream().noneMatch(statement -> statement.contains("for update")
        || statement.contains("for no key update")), reads::toString);
  }

  @Test void submissionAcquiresOneWriterLockAndReplaysTheOriginalReceiptAndAwards() {
    String uid = create("Returning player");
    profiles.ensureProfile(uid, "Returning player");
    var auth = principal(users.byId(uid).email());
    var request = linearWin(auth);
    entityManager.flush();
    entityManager.clear();
    sql.clear();
    var state = game.complete(auth, request);
    var statements = sql.statements().stream().map(String::toLowerCase).toList();
    var locks = statements.stream().filter(statement -> statement.contains("from app_users")
        && (statement.contains("for update") || statement.contains("for no key update"))).toList();
    assertEquals(1, locks.size(), locks::toString);
    assertFalse(locks.getFirst().contains("password_hash"));
    assertEquals(1, statements.stream().takeWhile(s -> !s.contains("insert into accepted_attempts"))
        .filter(s -> s.contains("from accepted_attempts")).count(), statements::toString);
    assertEquals(1, state.getProfile().getHistory().size());
    assertEquals(1, state.getProfile().getPracticeDays().size());
    assertEquals(achievements.forPlayer(uid), state.getAchievements());
    assertEquals(achievements.forAttempt(uid, request.getClientAttemptId().toString()), state.getNewAchievements());
    entityManager.clear();
    sql.clear();
    var retry = game.complete(auth, request);
    assertEquals(state.getProfile(), retry.getProfile());
    assertEquals(state.getAchievements(), retry.getAchievements());
    assertEquals(state.getNewAchievements(), retry.getNewAchievements());
    assertTrue(sql.statements().stream().noneMatch(s -> s.toLowerCase().contains("insert into")));
  }

  @Test void progressWriteKeepsFirstWinAndGroupsActivityByVietnameseDay() {
    String uid = create("Repeat player");
    profiles.ensureProfile(uid, "Repeat player");
    var completion = new LessonCompletionSnapshot(id -> true);
    var first = Instant.parse("2026-01-01T16:59:59Z");
    var last = first.plusSeconds(1);
    progress.recordAcceptedAttempt(uid, "linear", 1, completion, first.minusSeconds(1));
    var initial = snapshots.state(uid).getLessonProgress().getFirst();
    assertEquals("in_progress", initial.getStatus());
    assertNull(initial.getFirstCompletedAt());
    completion.add("linear", 1, first);
    progress.recordAcceptedAttempt(uid, "linear", 1, completion, first);
    progress.recordAcceptedAttempt(uid, "linear", 1, completion, last);
    var state = snapshots.state(uid);
    var lesson = state.getLessonProgress().getFirst();
    assertEquals("completed", lesson.getStatus());
    assertEquals(first.toString(), lesson.getFirstCompletedAt());
    assertEquals(last.toString(), lesson.getLastCompletedAt());
    assertEquals(List.of("2026-01-01", "2026-01-02"), state.getProfile().getPracticeDays());
  }

  @Test void firstSubmissionCanInitializeProfileAndLaterWinsPreserveEarlierHistory() {
    String uid = create("New player without profile");
    var auth = principal(users.byId(uid).email());
    var request = linearWin(auth);
    assertTrue(accounts.findGameProfile(uid).isEmpty());
    var first = game.complete(auth, request);
    assertEquals("New player without profi", first.getProfile().getName());
    var again = game.complete(auth, linearWin(auth));
    assertEquals(2, again.getProfile().getHistory().size());
    assertTrue(again.getProfile().getHistory().containsAll(first.getProfile().getHistory()));
    assertEquals(first.getAchievements(), again.getAchievements());
    assertTrue(again.getNewAchievements().isEmpty());
    assertEquals(1, again.getLessonProgress().size());
  }

  private CompleteLessonRequest linearWin(UsernamePasswordAuthenticationToken auth) {
    var deck = challenges.issue(auth, "linear", null, GameDifficulty.EASY, null, null, false);
    int index = deck.input().indexOf(deck.target());
    var actions = new ArrayList<GameplayActionRequest>();
    for (int i = 0; i <= index; i++) actions.add(new GameplayActionRequest("scan", i));
    actions.add(new GameplayActionRequest("claim", index));
    return new CompleteLessonRequest(UUID.fromString(deck.clientAttemptId()), "linear", 1, null, actions);
  }

  @Test void stateReusesOnlyPublicRulesAndReadsCatalogAndLeaderboardEditsImmediately() {
    String first = create("First player"), second = create("Second player");
    profiles.ensureProfile(first, "First player");
    profiles.ensureProfile(second, "Second player");
    var firstAuth = principal(users.byId(first).email());
    var secondAuth = principal(users.byId(second).email());
    entityManager.clear();
    sql.clear();
    var before = game.state(firstAuth);
    var other = game.state(secondAuth);
    assertEquals("First player", before.getProfile().getName());
    assertEquals("Second player", other.getProfile().getName());
    assertEquals(before.getLessonRules(), other.getLessonRules());
    assertFalse(before.getLessonRules().isEmpty());
    assertTrue(sql.statements().stream().noneMatch(s -> s.toLowerCase().contains("from algorithms ")),
        "An unchanged public catalog should already be prepared at startup.");
    entityManager.createNativeQuery("update algorithms set status='Draft' where id='linear'").executeUpdate();
    entityManager.createNativeQuery("update feature_toggles set enabled=not enabled where id='leaderboard'").executeUpdate();
    entityManager.clear();
    var changed = game.state(firstAuth);
    assertNotEquals(before.getLeaderboardEnabled(), changed.getLeaderboardEnabled());
    assertTrue(before.getLessonRules().stream().anyMatch(rule -> rule.getId().equals("linear") && rule.isPublished()));
    assertTrue(changed.getLessonRules().stream().anyMatch(rule -> rule.getId().equals("linear") && !rule.isPublished()));
  }

  @Test void freshProfileSkipsEmptyCollectionsButKeepsCourseDefaultsAndInitialAccess() {
    String uid = create("New player");
    profiles.ensureProfile(uid, "New player");
    sql.clear();
    var state = snapshots.state(uid);
    var reads = sql.statements().stream().map(String::toLowerCase)
        .filter(s -> s.contains("learner_activity_days") || s.contains("accepted_attempts")
            || s.contains("lesson_progress") || s.contains("completion_records") || s.contains("learning_attempts"))
        .toList();
    assertEquals(1, reads.size(), reads::toString);
    assertTrue(state.getProfile().getHistory().isEmpty());
    assertTrue(state.getProfile().getPracticeDays().isEmpty());
    assertFalse(state.getSelectionStarted());
    assertTrue(state.getMapBestStars().isEmpty());
    assertFalse(state.getUnlockedLessonIds().isEmpty());
    assertTrue(state.getMapCourseStages().values().stream().allMatch(stage -> stage == 0));
  }

  @Test void snapshotSeesUnflushedLegacyHistoryDaysAndIssuedSelectionWithoutTelemetry() {
    String uid = create("Imported player");
    profiles.ensureProfile(uid, "Imported player");
    Instant at = Instant.parse("2026-01-02T03:04:05.123456Z");
    for (int i = 0; i < 52; i++) {
      entityManager.persist(new AcceptedAttempt(uid, UUID.randomUUID().toString(), i == 51 ? "linear" : "bubble",
          1, null, false, new UUID(0, i + 1).toString(), at.plusSeconds(i / 2), "legacy_practice"));
    }
    for (int day : List.of(2, 1))
      entityManager.persist(new LearnerActivityDay(uid, LocalDate.of(2026, 1, day), at, at));
    entityManager.persist(new GameChallenge(UUID.randomUUID().toString(), uid, "selection", null, "easy", "[]", 60));
    var state = snapshots.state(uid);
    assertTrue(state.getSelectionStarted());
    assertEquals(List.of("2026-01-01", "2026-01-02"), state.getProfile().getPracticeDays());
    var history = state.getProfile().getHistory();
    assertEquals(50, history.size());
    assertEquals("linear", history.getFirst().getLesson());
    assertEquals(at.plusSeconds(25).toString(), history.getFirst().getAt());
    assertEquals(at.plusSeconds(1).toString(), history.getLast().getAt());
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
    var page = users.search(user.email(), UserRole.LEARNER, PageRequest.of(0, 10));
    assertEquals(List.of(active), page.getContent().stream().map(account -> account.id()).toList());
    auth.profile(principal(user.email()));
    var accountSelects = sql.statements().stream().map(String::toLowerCase)
        .filter(statement -> statement.contains("from app_users")).toList();
    assertFalse(accountSelects.isEmpty());
    assertTrue(accountSelects.stream().noneMatch(statement -> statement.contains("avatar_image")
        || statement.matches("(?s).*\\bselect\\s+(?:\\w+\\.)?\\*.*")), accountSelects::toString);
    var now = Instant.now();
    assertNotNull(leaderboard.player(active, now));
    assertNull(leaderboard.player(untouched, now));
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
