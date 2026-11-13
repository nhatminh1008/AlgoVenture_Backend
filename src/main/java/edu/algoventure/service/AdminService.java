package edu.algoventure.service;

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

import org.springframework.security.core.Authentication;

public interface AdminService {
    String actor(Authentication a);
    List<AccountResponse> allUsers();
    AccountResponse createUser(Authentication a, CreateUserRequest v);
    AccountResponse updateUser(Authentication a, String id, UpdateUserRequest v);
    void deactivateUser(Authentication a, String id);
    AccountResponse updateMyProfile(Authentication a, UpdatePersonalProfileRequest v);
    AccountResponse updateLearnerProfile(Authentication a, String learnerId, UpdatePersonalProfileRequest v);
    List<AlgorithmResponse> algorithms();
    List<AlgorithmResponse> configure(Authentication a, String id, UpdateAlgorithmRequest v);
    List<FeatureResponse> features();
    List<FeatureResponse> toggle(Authentication a, String id, UpdateFeatureRequest v);
    SystemSettingsResponse settings();
    SystemSettingsResponse settings(Authentication a, UpdateSettingsRequest v);
    AdminAnalyticsResponse analytics();
    AdminExportResponse export();
    List<ClassroomResponse> classes();
    ClassroomResponse createClass(Authentication a, SaveAdminClassroomRequest request);
    ClassroomResponse updateClass(Authentication a, String classId, SaveAdminClassroomRequest request);
    void archiveClass(Authentication a, String classId);
    List<ClassroomResponse> assignInstructor(Authentication a, String id, AssignInstructorRequest v);
    List<ClassMemberResponse> enroll(Authentication a, String id, EnrollMemberRequest v);
    List<ClassMemberResponse> members(String id);
    void unenroll(Authentication a, String id, String uid);
}
