package edu.algoventure.controller;

import edu.algoventure.enums.UserRole;
import jakarta.validation.constraints.NotNull;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.FeatureResponse;
import edu.algoventure.dto.response.InsertionScoringVersion;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.dto.response.AdminAnalyticsResponse;
import edu.algoventure.dto.response.AdminClassroomPage;
import edu.algoventure.dto.response.AdminUserPage;
import edu.algoventure.dto.response.AuditLogPage;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.ClassMemberResponse;

import java.time.LocalDate;
import java.util.List;

import edu.algoventure.dto.request.CreateUserRequest;
import edu.algoventure.dto.request.SetClassroomLockRequest;
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdateAdminProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;

import edu.algoventure.dto.request.AchievementRuleRequest;
import edu.algoventure.dto.response.AchievementRuleResponse;
import edu.algoventure.service.AchievementService;
import edu.algoventure.service.AdminService;
import edu.algoventure.service.CatalogService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final AchievementService achievements;
    private final CatalogService catalog;
    @GetMapping(value = "/users", params = "!page")
    public ResponseEntity<List<AccountResponse>> getAllUsers() {
        return ResponseEntity.ok(adminService.allUsers());
    }

    @GetMapping(value = "/users", params = "page")
    public ResponseEntity<AdminUserPage> getUserPage(
            @RequestParam @Min(0) @Max(Integer.MAX_VALUE / 50) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
            @RequestParam(defaultValue = "") @Size(max = 400) String q,
            @RequestParam(defaultValue = "all") @Pattern(regexp = "(?i)all|admin|instructor|learner") String role) {
        UserRole filter = "all".equalsIgnoreCase(role) ? null : UserRole.fromValue(role.toLowerCase(java.util.Locale.ROOT));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(adminService.userPage(page, size, q.strip(), filter));
    }

    // Kiểm tra quyền khóa và mở khóa tài khoản.
    @GetMapping("/users/access-actions")
    public ResponseEntity<Void> accountAccessActions() {
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/users")
    public ResponseEntity<AccountResponse> createUser(Authentication authentication,
                                                      @Valid @RequestBody CreateUserRequest createUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminService.createUser(authentication, createUser));
    }

    @PutMapping("/users/{userId}/lock")
    public ResponseEntity<Void> lockUser(Authentication authentication, @PathVariable String userId) {
        adminService.lockUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/unlock")
    public ResponseEntity<Void> unlockUser(Authentication authentication, @PathVariable String userId) {
        adminService.unlockUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/deactivate")
    public ResponseEntity<Void> deactivateUser(Authentication authentication, @PathVariable String userId) {
        adminService.deactivateUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/reactivate")
    public ResponseEntity<Void> reactivateUser(Authentication authentication, @PathVariable String userId) {
        adminService.reactivateUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    // Đổi vai trò của tài khoản.
    @GetMapping("/users/{userId}/role-dependencies")
    public ResponseEntity<List<ClassroomResponse>> roleDependencies(@PathVariable String userId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(adminService.roleDependencies(userId));
    }

    @PutMapping("/users/{userId}/role")
    public AccountResponse changeUserRole(Authentication authentication, @PathVariable String userId,
                                          @Valid @RequestBody RoleChange request) {
        return adminService.changeUserRole(authentication, userId, request.role());
    }

    public record RoleChange(@NotNull UserRole role) {}

    // Cập nhật hồ sơ của quản trị viên đang đăng nhập.
    @PutMapping("/me/profile")
    public ResponseEntity<AccountResponse> updateMyProfile(Authentication authentication,
                                                           @Valid @RequestBody UpdateAdminProfileRequest profile) {
        return ResponseEntity.ok(adminService.updateMyProfile(authentication, profile));
    }

    // Lấy danh sách thuật toán và cấu hình hiện tại.
    @GetMapping("/algorithms")
    public ResponseEntity<List<AlgorithmResponse>> getAlgorithms() {
        return ResponseEntity.ok(adminService.algorithms());
    }

    @GetMapping("/algorithms/{algorithmId}/scoring-versions")
    public List<InsertionScoringVersion> scoringHistory(@PathVariable String algorithmId,
                                                     @RequestParam(required = false) Long beforeVersion) {
        return adminService.scoringHistory(algorithmId, beforeVersion);
    }

    // Cập nhật cấu hình cho một thuật toán.
    @PutMapping("/algorithms/{algorithmId}")
    public ResponseEntity<List<AlgorithmResponse>> configureAlgorithm(Authentication authentication,
                                                                      @PathVariable String algorithmId,
                                                                      @Valid @RequestBody UpdateAlgorithmRequest algorithm) {
        return ResponseEntity.ok(adminService.configure(authentication, algorithmId, algorithm));
    }

    @GetMapping("/achievements")
    public List<AchievementRuleResponse> achievementRules() {
        return achievements.rules();
    }

    @PutMapping("/achievements/{id}")
    public AchievementRuleResponse updateAchievement(Authentication authentication, @PathVariable String id,
                                                     @Valid @RequestBody AchievementRuleRequest request) {
        return achievements.setEnabled(id, adminService.actor(authentication), request.enabled());
    }

    // Lấy trạng thái các tính năng.
    @GetMapping("/features")
    public ResponseEntity<List<FeatureResponse>> getFeatures() {
        return ResponseEntity.ok(adminService.features());
    }

    // Bật hoặc tắt một tính năng.
    @PutMapping("/features/{featureId}")
    public ResponseEntity<List<FeatureResponse>> toggleFeature(Authentication authentication,
                                                               @PathVariable String featureId,
                                                               @Valid @RequestBody UpdateFeatureRequest feature) {
        return ResponseEntity.ok(adminService.toggle(authentication, featureId, feature));
    }

    // Lấy cấu hình hệ thống.
    @GetMapping("/settings")
    public ResponseEntity<SystemSettingsResponse> getSettings() {
        return ResponseEntity.ok(adminService.settings());
    }

    @PutMapping("/settings")
    public ResponseEntity<SystemSettingsResponse> updateSettings(Authentication authentication,
                                                                 @Valid @RequestBody UpdateSettingsRequest settings) {
        return ResponseEntity.ok(adminService.settings(authentication, settings));
    }

    @GetMapping("/analytics")
    public ResponseEntity<AdminAnalyticsResponse> getAnalytics() {
        return ResponseEntity.ok(adminService.analytics());
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<AuditLogPage> auditLog(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(50) int size,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) @Pattern(regexp = "[a-zA-Z0-9._-]{1,100}") String kind,
            @RequestParam(required = false) @Size(max = 120) String q,
            @RequestParam(required = false) @Size(max = 60) List<@Pattern(regexp = "[a-zA-Z0-9._-]{1,100}") String> matchingKinds) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(adminService.auditLog(page, size, fromDate, toDate, kind, q, matchingKinds));
    }

    @GetMapping("/export")
    public ResponseEntity<AdminExportResponse> exportData() {
        return ResponseEntity.ok(adminService.export());
    }

    // Lấy danh mục chủ đề thuật toán.
    @GetMapping("/curriculum")
    public ResponseEntity<JsonNode> getCurriculum() {
        return ResponseEntity.ok(catalog.algorithmTopics());
    }

    // Lấy danh sách tất cả lớp học.
    @GetMapping(value = "/classes", params = "!page")
    public ResponseEntity<List<ClassroomResponse>> getAllClasses() {
        return ResponseEntity.ok(adminService.classes());
    }

    @GetMapping(value = "/classes", params = "page")
    public ResponseEntity<AdminClassroomPage> getClassPage(
            @RequestParam @Min(0) @Max(Integer.MAX_VALUE / 50) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(adminService.classPage(page, size));
    }

    @PutMapping("/classes/{classId}/lock")
    public ResponseEntity<ClassroomResponse> setClassLocked(Authentication authentication, @PathVariable String classId,
                                                            @Valid @RequestBody SetClassroomLockRequest lock) {
        return ResponseEntity.ok(adminService.setClassLocked(authentication, classId, lock.locked()));
    }

    // Lấy danh sách thành viên của một lớp.
    @GetMapping("/classes/{classId}/members")
    public ResponseEntity<List<ClassMemberResponse>> getMembers(@PathVariable String classId) {
        return ResponseEntity.ok(adminService.members(classId));
    }

    // Lấy các bộ thử thách đã giao trong lớp.
    @GetMapping("/classes/{classId}/challenge-sets")
    public ResponseEntity<List<AssignmentResponse>> getChallengeSets(@PathVariable String classId) {
        return ResponseEntity.ok(adminService.challengeSets(classId));
    }
}
