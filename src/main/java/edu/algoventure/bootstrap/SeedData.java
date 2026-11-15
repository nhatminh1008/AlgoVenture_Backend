package edu.algoventure.bootstrap;

import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AlgorithmDifficulty;

import edu.algoventure.model.Algorithm;
import edu.algoventure.model.FeatureToggle;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.FeatureToggleRepository;
import edu.algoventure.service.AccountService;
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
    private final AlgorithmRepository algorithms;
    private final FeatureToggleRepository features;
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
            AlgorithmRepository algorithms,
            FeatureToggleRepository features,
            AccountService users) {
        this.algorithms = algorithms;
        this.features = features;
        this.store = store;
        this.passwords = passwords;
        this.users = users;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Catalog entries are product data, not fabricated learner results.
        for (var topic : store.catalog().topics())
            for (var lesson : topic.path("lessons")) {
                if (!algorithms.existsById(lesson.get(0).asText()))
                    algorithms.save(new Algorithm(
                            lesson.get(0).asText(), topic.path("id").asText(), lesson.get(1).asText(),
                            AlgorithmDifficulty.EASY, AlgorithmStatus.PUBLISHED, store.encode(Map.of("timeLimit", 300,
                            "starThresholds", List.of(100, 200, 300), "hintsAllowed", true,
                            "prerequisites", List.of()))));
            }
        String[][] featureRows = {
                {"adaptive", "Learning", "Adaptive Difficulty", "Điều chỉnh theo kết quả học tập"},
                {"sandbox", "Learning", "Visualizer Sandbox", "Thực hành với dữ liệu tùy chỉnh"},
                {"xp", "Learning", "Gamified XP Rewards", "Phần thưởng học tập"},
                {"practice", "Learning", "Practice Mode", "Luyện tập lại bài học"},
                {"leaderboard", "Social", "Leaderboard", "Bảng xếp hạng"},
                {"badges", "Social", "Achievements & Badges", "Thành tích học tập"},
                {"offline", "System", "Offline Mode", "Đồng bộ khi có kết nối"},
                {"bilingual", "System", "Bilingual Support", "Tiếng Việt và tiếng Anh"}
        };
        for (String[] f : featureRows)
            if (!features.existsById(f[0]))
                features.save(new FeatureToggle(f[0], f[1], f[2], f[3], false));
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
