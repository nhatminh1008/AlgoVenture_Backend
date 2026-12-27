package edu.algoventure.bootstrap;

import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AlgorithmDifficulty;

import edu.algoventure.service.AccountService;
import edu.algoventure.service.PortalService;

import java.util.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class SeedData implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final AccountService users;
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
            JdbcTemplate jdbc,
            AccountService users) {
        this.jdbc = jdbc;
        this.store = store;
        this.passwords = passwords;
        this.users = users;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Serialize startup across replicas, including the two optional account creations.
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext(current_schema()), hashtext('algoventure:seed'))");
        var existingLessons = new HashSet<>(jdbc.queryForList("SELECT id FROM algorithms", String.class));
        var missingLessons = new ArrayList<Object[]>();
        String defaultConfig = store.encode(Map.of("timeLimit", 300, "starThresholds", List.of(100, 200, 300),
                "hintsAllowed", true, "prerequisites", List.of()));
        for (var topic : store.catalog().topics()) {
            for (var lesson : topic.path("lessons")) {
                String id = lesson.get(0).asText();
                if (existingLessons.add(id))
                    missingLessons.add(new Object[]{id, topic.path("id").asText(), lesson.get(1).asText(),
                            AlgorithmDifficulty.EASY.value(), AlgorithmStatus.PUBLISHED.storedValue(), defaultConfig});
            }
        }
        // V49 advances cache versions on every INSERT statement, even if it inserts zero rows.
        if (!missingLessons.isEmpty()) jdbc.batchUpdate("""
                INSERT INTO algorithms (id, topic_id, name, difficulty, status, config)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
                """, missingLessons);
        String[][] featureRows = {
                {"adaptive", "Learning", "Next difficulty suggestions", "Gợi ý độ khó sau khi hoàn thành màn"},
                {"sandbox", "Learning", "Visualizer Sandbox", "Thực hành với dữ liệu tùy chỉnh"},
                {"xp", "Learning", "Show leaderboard scores", "Hiển thị điểm trên bảng xếp hạng"},
                {"practice", "Learning", "AI practice suggestions", "Luyện tập theo đề xuất AI"},
                {"leaderboard", "Social", "Leaderboard", "Bảng xếp hạng"},
                {"badges", "Social", "Show badges and award notifications", "Hiện huy hiệu và thông báo nhận thưởng"},
                {"offline", "System", "Use cached lesson data", "Dùng dữ liệu bài học đã lưu"},
                {"bilingual", "System", "Bilingual Support", "Tiếng Việt và tiếng Anh"}
        };
        var existingFeatures = new HashSet<>(jdbc.queryForList("SELECT id FROM feature_toggles", String.class));
        var missingFeatures = new ArrayList<Object[]>();
        for (String[] feature : featureRows) {
            if (!existingFeatures.contains(feature[0])) missingFeatures.add(feature);
        }
        if (!missingFeatures.isEmpty()) jdbc.batchUpdate("""
                INSERT INTO feature_toggles (id, category, title, description, enabled)
                VALUES (?, ?, ?, ?, false) ON CONFLICT (id) DO NOTHING
                """, missingFeatures);
        if (!enabled) return;
        if (adminPassword.length() < 10 || instructorPassword.length() < 10)
            throw new IllegalStateException(
                    "Seed passwords must be provided and contain at least 10 characters");
        addUser("admin@algoventure.edu", "Alex Rivera", UserRole.ADMIN, adminPassword);
        addUser("instructor@algoventure.edu", "Elena Rostova", UserRole.INSTRUCTOR, instructorPassword);
    }

    public void addUser(String email, String name, UserRole role, String password) {
        if (!users.existsByEmail(email))
            users.create(
                    store.id(),
                    email,
                    name,
                    passwords.encode(password),
                    role,
                    UserStatus.ACTIVE);
    }
}
