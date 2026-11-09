package edu.algoventure.controller;

import edu.algoventure.service.AdminService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdminDtos.*;
import static edu.algoventure.dto.PortalDtos.*;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;

    @GetMapping("/users")
    public ResponseEntity<?> getAllUsers() {
        return ResponseEntity.ok(adminService.allUsers());
    }

    @PostMapping("/users")
    public ResponseEntity<?> createUser(Authentication authentication,
                                        @Valid @RequestBody CreateUser createUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminService.createUser(authentication, createUser));
    }

    @PutMapping("/users/{userId}")
    public ResponseEntity<?> updateUser(Authentication authentication,
                                        @PathVariable String userId,
                                        @Valid @RequestBody UpdateUser updateUser) {
        return ResponseEntity.ok(adminService.updateUser(authentication, userId, updateUser));
    }

    /** Soft delete: retains the account row and related history, but revokes access immediately. */
    @DeleteMapping("/users/{userId}")
    public ResponseEntity<Void> deactivateUser(Authentication authentication, @PathVariable String userId) {
        adminService.deactivateUser(authentication, userId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/profile")
    public ResponseEntity<?> updateMyProfile(Authentication authentication,
                                             @Valid @RequestBody PersonalProfile profile) {
        return ResponseEntity.ok(adminService.updateMyProfile(authentication, profile));
    }

    @PutMapping("/learners/{learnerId}/profile")
    public ResponseEntity<?> updateLearnerProfile(Authentication authentication,
                                                  @PathVariable String learnerId,
                                                  @Valid @RequestBody PersonalProfile profile) {
        return ResponseEntity.ok(adminService.updateLearnerProfile(authentication, learnerId, profile));
    }

    @GetMapping("/algorithms")
    public ResponseEntity<?> getAlgorithms() {
        return ResponseEntity.ok(adminService.algorithms());
    }

    @PutMapping("/algorithms/{algorithmId}")
    public ResponseEntity<?> configureAlgorithm(Authentication authentication,
                                                 @PathVariable String algorithmId,
                                                 @Valid @RequestBody Algorithm algorithm) {
        return ResponseEntity.ok(adminService.configure(authentication, algorithmId, algorithm));
    }

    @GetMapping("/features")
    public ResponseEntity<?> getFeatures() {
        return ResponseEntity.ok(adminService.features());
    }

    @PutMapping("/features/{featureId}")
    public ResponseEntity<?> toggleFeature(Authentication authentication,
                                           @PathVariable String featureId,
                                           @Valid @RequestBody Feature feature) {
        return ResponseEntity.ok(adminService.toggle(authentication, featureId, feature));
    }

    @GetMapping("/settings")
    public ResponseEntity<?> getSettings() {
        return ResponseEntity.ok(adminService.settings());
    }

    @PutMapping("/settings")
    public ResponseEntity<?> updateSettings(Authentication authentication,
                                            @Valid @RequestBody Settings settings) {
        return ResponseEntity.ok(adminService.settings(authentication, settings));
    }

    @GetMapping("/analytics")
    public ResponseEntity<?> getAnalytics() {
        return ResponseEntity.ok(adminService.analytics());
    }

    @GetMapping("/export")
    public ResponseEntity<?> exportData() {
        return ResponseEntity.ok(adminService.export());
    }

    @GetMapping("/classes")
    public ResponseEntity<?> getAllClasses() {
        return ResponseEntity.ok(adminService.classes());
    }

    @PutMapping("/classes/{classId}/instructor")
    public ResponseEntity<?> assignInstructor(Authentication authentication,
                                              @PathVariable String classId,
                                              @Valid @RequestBody AssignInstructor assignInstructor) {
        return ResponseEntity.ok(adminService.assignInstructor(authentication, classId, assignInstructor));
    }

    @PostMapping("/classes/{classId}/members")
    public ResponseEntity<?> enrollMember(Authentication authentication,
                                          @PathVariable String classId,
                                          @Valid @RequestBody Enrollment enrollment) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminService.enroll(authentication, classId, enrollment));
    }

    @GetMapping("/classes/{classId}/members")
    public ResponseEntity<?> getMembers(@PathVariable String classId) {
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
