package edu.algoventure.service;

import edu.algoventure.enums.UserRole;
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
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdateAdminProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;

import org.springframework.security.core.Authentication;

public interface AdminService {
    String actor(Authentication a);

    List<AccountResponse> allUsers();
    AdminUserPage userPage(int page, int size, String query, UserRole role);

    AccountResponse createUser(Authentication a, CreateUserRequest v);

    void lockUser(Authentication a, String id);
    void unlockUser(Authentication a, String id);
    void deactivateUser(Authentication a, String id);
    void reactivateUser(Authentication a, String id);
    List<ClassroomResponse> roleDependencies(String userId);
    AccountResponse changeUserRole(Authentication a, String id, UserRole role);

    AccountResponse updateMyProfile(Authentication a, UpdateAdminProfileRequest v);

    List<AlgorithmResponse> algorithms();

    List<InsertionScoringVersion> scoringHistory(String lesson, Long beforeVersion);

    List<AlgorithmResponse> configure(Authentication a, String id, UpdateAlgorithmRequest v);

    List<FeatureResponse> features();

    List<FeatureResponse> toggle(Authentication a, String id, UpdateFeatureRequest v);

    SystemSettingsResponse settings();

    SystemSettingsResponse settings(Authentication a, UpdateSettingsRequest v);

    AdminAnalyticsResponse analytics();
    AuditLogPage auditLog(int page, int size, LocalDate fromDate, LocalDate toDate, String kind,
                          String query, List<String> matchingKinds);

    AdminExportResponse export();

    List<ClassroomResponse> classes();

    AdminClassroomPage classPage(int page, int size);

    ClassroomResponse setClassLocked(Authentication a, String id, boolean locked);

    List<ClassMemberResponse> members(String id);

    List<AssignmentResponse> challengeSets(String classId);
}
