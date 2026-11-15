package edu.algoventure.controller;

import edu.algoventure.enums.UserRole;
import jakarta.validation.constraints.NotNull;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.FeatureResponse;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.dto.response.AdminAnalyticsResponse;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.ClassMemberResponse;

import java.util.List;

import edu.algoventure.dto.request.CreateUserRequest;
import edu.algoventure.dto.request.SetClassroomLockRequest;
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdateAdminProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;

import edu.algoventure.service.AdminService;
import edu.algoventure.service.CatalogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final CatalogService catalog;

    @GetMapping("/users")
    public ResponseEntity<List<AccountResponse>> getAllUsers() {
        return ResponseEntity.ok(adminService.allUsers());
    }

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

    @PutMapping("/users/{userId}/role")
    public AccountResponse changeUserRole(Authentication authentication, @PathVariable String userId,
                                          @Valid @RequestBody RoleChange request) {
        return adminService.changeUserRole(authentication, userId, request.role());
    }

    public record RoleChange(@NotNull UserRole role) {}

    @PutMapping("/me/profile")
    public ResponseEntity<AccountResponse> updateMyProfile(Authentication authentication,
                                                           @Valid @RequestBody UpdateAdminProfileRequest profile) {
        return ResponseEntity.ok(adminService.updateMyProfile(authentication, profile));
    }

    @GetMapping("/algorithms")
    public ResponseEntity<List<AlgorithmResponse>> getAlgorithms() {
        return ResponseEntity.ok(adminService.algorithms());
    }

    @PutMapping("/algorithms/{algorithmId}")
    public ResponseEntity<List<AlgorithmResponse>> configureAlgorithm(Authentication authentication,
                                                                      @PathVariable String algorithmId,
                                                                      @Valid @RequestBody UpdateAlgorithmRequest algorithm) {
        return ResponseEntity.ok(adminService.configure(authentication, algorithmId, algorithm));
    }

    @GetMapping("/features")
    public ResponseEntity<List<FeatureResponse>> getFeatures() {
        return ResponseEntity.ok(adminService.features());
    }

    @PutMapping("/features/{featureId}")
    public ResponseEntity<List<FeatureResponse>> toggleFeature(Authentication authentication,
                                                               @PathVariable String featureId,
                                                               @Valid @RequestBody UpdateFeatureRequest feature) {
        return ResponseEntity.ok(adminService.toggle(authentication, featureId, feature));
    }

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

    @GetMapping("/export")
    public ResponseEntity<AdminExportResponse> exportData() {
        return ResponseEntity.ok(adminService.export());
    }

    @GetMapping("/curriculum")
    public ResponseEntity<JsonNode> getCurriculum() {
        return ResponseEntity.ok(catalog.algorithmTopics());
    }

    @GetMapping("/classes")
    public ResponseEntity<List<ClassroomResponse>> getAllClasses() {
        return ResponseEntity.ok(adminService.classes());
    }

    @PutMapping("/classes/{classId}/lock")
    public ResponseEntity<ClassroomResponse> setClassLocked(Authentication authentication, @PathVariable String classId,
                                                            @Valid @RequestBody SetClassroomLockRequest lock) {
        return ResponseEntity.ok(adminService.setClassLocked(authentication, classId, lock.locked()));
    }

    @GetMapping("/classes/{classId}/members")
    public ResponseEntity<List<ClassMemberResponse>> getMembers(@PathVariable String classId) {
        return ResponseEntity.ok(adminService.members(classId));
    }

    @GetMapping("/classes/{classId}/challenge-sets")
    public ResponseEntity<List<AssignmentResponse>> getChallengeSets(@PathVariable String classId) {
        return ResponseEntity.ok(adminService.challengeSets(classId));
    }
}
