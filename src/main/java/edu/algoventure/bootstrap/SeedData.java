package edu.algoventure.bootstrap;

import edu.algoventure.model.Catalog;
import edu.algoventure.repository.SeedRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.service.PortalService;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SeedData implements ApplicationRunner {
  private final SeedRepository repository;
  private final UserRepository users;
  private final PortalService store;

  private final PasswordEncoder passwords;

  @Value("${app.seed.enabled}")
  public boolean enabled;

  @Value("${app.seed.admin-password}")
  public String adminPassword;

  @Value("${app.seed.instructor-password}")
  public String instructorPassword;

  public SeedData(
      PortalService store,
      PasswordEncoder passwords,
      SeedRepository repository,
      UserRepository users) {
    this.repository = repository;
    this.store = store;
    this.passwords = passwords;
    this.users = users;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    // Catalog entries are product data, not fabricated learner results.
    for (var topic : store.catalog().topics)
      for (var lesson : topic.path("lessons")) {
        if (repository.countAlgorithm(
                    Integer.class,
                    lesson.get(0).asText())
            == 0)
          repository.insertAlgorithm(
                  lesson.get(0).asText(),
                  topic.path("id").asText(),
                  lesson.get(1).asText(),
                  "Easy",
                  "Published",
                  store.encode(
                      Map.of(
                          "timeLimit",
                          300,
                          "starThresholds",
                          List.of(100, 200, 300),
                          "hintsAllowed",
                          true,
                          "prerequisites",
                          List.of())));
      }
    String[][] features = {
      {"adaptive", "Learning", "Adaptive Difficulty", "Điều chỉnh theo kết quả học tập"},
      {"sandbox", "Learning", "Visualizer Sandbox", "Thực hành với dữ liệu tùy chỉnh"},
      {"xp", "Learning", "Gamified XP Rewards", "Phần thưởng học tập"},
      {"practice", "Learning", "Practice Mode", "Luyện tập lại bài học"},
      {"leaderboard", "Social", "Leaderboard", "Bảng xếp hạng"},
      {"badges", "Social", "Achievements & Badges", "Thành tích học tập"},
      {"offline", "System", "Offline Mode", "Đồng bộ khi có kết nối"},
      {"bilingual", "System", "Bilingual Support", "Tiếng Việt và tiếng Anh"}
    };
    for (String[] f : features)
      if (repository.countFeature( Integer.class, f[0])
          == 0)
        repository.insertFeature(
                f[0],
                f[1],
                f[2],
                f[3],
                false);
    if (!enabled) return;
    if (adminPassword.length() < 10 || instructorPassword.length() < 10)
      throw new IllegalStateException(
          "Seed passwords must be provided and contain at least 10 characters");
    addUser("admin@algoventure.edu", "Alex Rivera", "admin", adminPassword);
    addUser("instructor@algoventure.edu", "Elena Rostova", "instructor", instructorPassword);
  }

  public void addUser(String email, String name, String role, String password) {
    if (!users.existsByEmail(email))
      users.create(
          store.id(),
          email,
          name,
          passwords.encode(password),
          role,
          "Active");
  }
}
