package edu.algoventure.controller;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.FeatureResponse;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.dto.response.AdminAnalyticsResponse;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.ClassMemberResponse;
import java.util.List;

import edu.algoventure.dto.request.AssignInstructorRequest;
import edu.algoventure.dto.request.SaveAdminClassroomRequest;
import edu.algoventure.dto.request.CreateUserRequest;
import edu.algoventure.dto.request.EnrollMemberRequest;
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;
import edu.algoventure.dto.request.UpdateUserRequest;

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

    @PostMapping("/users")
    public ResponseEntity<AccountResponse> createUser(Authentication authentication,
                                        @Valid @RequestBody CreateUserRequest createUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminService.createUser(authentication, createUser));
    }

    @PutMapping("/users/{userId}")
    public ResponseEntity<AccountResponse> updateUser(Authentication authentication,
                                        @PathVariable String userId,
                                        @Valid @RequestBody UpdateUserRequest updateUser) {
        return ResponseEntity.ok(adminService.updateUser(authentication, userId, updateUser));
    }

    /** Soft delete: retains the account row and related history, but revokes access immediately. */
    @DeleteMapping("/users/{userId}")
    public ResponseEntity<Void> deactivateUser(Authentication authentication, @PathVariable String userId) {
        adminService.deactivateUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/profile")
    public ResponseEntity<AccountResponse> updateMyProfile(Authentication authentication,
                                             @Valid @RequestBody UpdatePersonalProfileRequest profile) {
        return ResponseEntity.ok(adminService.updateMyProfile(authentication, profile));
    }

    @PutMapping("/learners/{learnerId}/profile")
    public ResponseEntity<AccountResponse> updateLearnerProfile(Authentication authentication,
                                                  @PathVariable String learnerId,
                                                  @Valid @RequestBody UpdatePersonalProfileRequest profile) {
        return ResponseEntity.ok(adminService.updateLearnerProfile(authentication, learnerId, profile));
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
        return ResponseEntity.ok(catalog.classroomTopics(false));
    }

    @GetMapping("/classes")
    public ResponseEntity<List<ClassroomResponse>> getAllClasses() {
        return ResponseEntity.ok(adminService.classes());
    }

    @PostMapping("/classes")
    public ResponseEntity<ClassroomResponse> createClass(Authentication authentication,
            @Valid @RequestBody SaveAdminClassroomRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(adminService.createClass(authentication, request));
    }

    @PutMapping("/classes/{classId}")
    public ResponseEntity<ClassroomResponse> updateClass(Authentication authentication, @PathVariable String classId,
            @Valid @RequestBody SaveAdminClassroomRequest request) {
        return ResponseEntity.ok(adminService.updateClass(authentication, classId, request));
    }

    @DeleteMapping("/classes/{classId}")
    public ResponseEntity<Void> archiveClass(Authentication authentication, @PathVariable String classId) {
        adminService.archiveClass(authentication, classId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/classes/{classId}/instructor")
    public ResponseEntity<List<ClassroomResponse>> assignInstructor(Authentication authentication,
                                              @PathVariable String classId,
                                              @Valid @RequestBody AssignInstructorRequest assignInstructor) {
        return ResponseEntity.ok(adminService.assignInstructor(authentication, classId, assignInstructor));
    }

    @PostMapping("/classes/{classId}/members")
    public ResponseEntity<List<ClassMemberResponse>> enrollMember(Authentication authentication,
                                          @PathVariable String classId,
                                          @Valid @RequestBody EnrollMemberRequest enrollment) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminService.enroll(authentication, classId, enrollment));
    }

    @GetMapping("/classes/{classId}/members")
    public ResponseEntity<List<ClassMemberResponse>> getMembers(@PathVariable String classId) {
        return ResponseEntity.ok(adminService.members(classId));
    }

    @DeleteMapping("/classes/{classId}/members/{userId}")
    public ResponseEntity<Void> unenrollMember(Authentication authentication,
                                               @PathVariable String classId,
                                               @PathVariable String userId) {
        adminService.unenroll(authentication, classId, userId);
        return ResponseEntity.noContent().build();
    }
}
