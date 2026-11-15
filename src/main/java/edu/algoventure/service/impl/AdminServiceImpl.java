package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.LessonConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.AccountProfileFields;
import edu.algoventure.dto.request.AssignInstructorRequest;
import edu.algoventure.dto.request.SaveAdminClassroomRequest;
import edu.algoventure.dto.request.CreateUserRequest;
import edu.algoventure.dto.request.EnrollMemberRequest;
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;
import edu.algoventure.dto.request.UpdateUserRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AdminAnalyticsResponse;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.AnalyticsCountsResponse;
import edu.algoventure.dto.response.AuditLogResponse;
import edu.algoventure.dto.response.ClassMemberResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.FeatureResponse;
import edu.algoventure.dto.response.RoleCountResponse;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Enrollment;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.repository.AuditEventRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.repository.EnrollmentRepository;
import edu.algoventure.repository.FeatureToggleRepository;
import edu.algoventure.repository.MaterialRepository;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.repository.SystemSettingRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdminService;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.PortalService;

import java.time.Instant;
import java.util.*;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class AdminServiceImpl implements AdminService {
    private final PortalService store;
    private final AuditService auditService;

    private final AccountService users;

    private final PasswordEncoder passwords;
    private final ClassroomRepository classrooms;
    private final ClassroomService classroomService;
    private final EnrollmentRepository enrollments;

    private final AccountRepository accounts;
    private final AlgorithmRepository algorithms;
    private final AssignmentRepository assignments;
    private final AuditEventRepository auditEvents;
    private final FeatureToggleRepository features;
    private final MaterialRepository materials;
    private final QuizRepository quizzes;
    private final SystemSettingRepository settings;

    public String actor(Authentication a) {
        return users.byEmail(a.getName()).id();
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> allUsers() {
        return users.all();
    }


    public AccountResponse createUser(Authentication a, CreateUserRequest v) {
        PasswordPolicy.requireBcryptLength(v.getPassword());
        String id = store.id();
        users.create(
                id,
                v.getEmail().trim(),
                v.getName().trim(),
                passwords.encode(v.getPassword()),
                v.getRole(),
                v.getStatus());
        var created = updateAccountProfileFields(users.byId(id), v.getProfile());
        auditService.logAccountChange(actor(a), "user.create", id, List.of());
        return created;
    }


    public AccountResponse updateUser(Authentication a, String id, UpdateUserRequest v) {
        // Lock every admin row in a stable order to preserve at least one active administrator.
        long activeAdminCount = users.lockAndCountActiveAdmins();
        var previous = users.byIdForUpdate(id);
        String auditActor = actor(a);
        if (auditActor.equals(id)
                && (!previous.role().equals(v.getRole().value()) || !previous.status().equals(v.getStatus().value()))) {
            throw ApplicationException.validationFailed("Bạn không thể tự thay đổi vai trò hoặc trạng thái của mình.");
        }
        if (UserRole.ADMIN.value().equals(previous.role())
                && previous.status().equals(UserStatus.ACTIVE.value())
                && (v.getRole() != UserRole.ADMIN || v.getStatus() != UserStatus.ACTIVE)
                && activeAdminCount <= 1)
            throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
        if (v.getRole() != UserRole.INSTRUCTOR
                && classrooms.existsByInstructorId(id))
            throw ApplicationException.validationFailed("Hãy chuyển các lớp cho giảng viên khác trước khi đổi vai trò.");
        if (v.getRole() != UserRole.LEARNER
                && enrollments.existsByUserId(id))
            throw ApplicationException.validationFailed("Hãy gỡ đăng ký lớp trước khi đổi vai trò học viên.");
        var updated = users.updateProfile(id, v.getName().trim(), v.getRole(), v.getStatus());
        updated = updateAccountProfileFields(updated, v.getProfile());
        logAccountUpdate(auditActor, "user.update", previous, updated);
        return updated;
    }

    /**
     * Changes status only; account, enrolment and audit data are deliberately retained.
     */
    public void deactivateUser(Authentication a, String id) {
        long activeAdminCount = users.lockAndCountActiveAdmins();
        var user = users.byIdForUpdate(id);
        String auditActor = actor(a);
        if (auditActor.equals(id)) {
            throw ApplicationException.validationFailed("Bạn không thể tự vô hiệu hóa tài khoản của mình.");
        }
        if (UserRole.ADMIN.value().equals(user.role())
                && user.status().equals(UserStatus.ACTIVE.value())
                && activeAdminCount <= 1) {
            throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
        }
        if (!user.status().equals(UserStatus.DEACTIVATED.value())) {
            users.updateProfile(id, user.name(), UserRole.fromValue(user.role()), UserStatus.DEACTIVATED);
            auditService.logAccountChange(auditActor, "user.deactivate", id, List.of("status"));
        }
    }

    public AccountResponse updateMyProfile(Authentication a, UpdatePersonalProfileRequest v) {
        String id = actor(a);
        var previous = users.byIdForUpdate(id);
        var updated = users.updatePersonal(id, v.getEmail(), v.getName(), v.getDateOfBirth(), v.getPhone(), v.getAddress());
        logAccountUpdate(id, "admin.profile.update", previous, updated);
        return updated;
    }

    public AccountResponse updateLearnerProfile(Authentication a, String learnerId, UpdatePersonalProfileRequest v) {
        String actor = actor(a);
        var learner = users.byIdForUpdate(learnerId);
        if (!UserRole.LEARNER.value().equals(learner.role())) throw new ResourceNotFoundException();
        var updated = users.updatePersonal(learnerId, v.getEmail(), v.getName(), v.getDateOfBirth(), v.getPhone(), v.getAddress());
        logAccountUpdate(actor, "learner.profile.update", learner, updated);
        return updated;
    }

    private AccountResponse updateAccountProfileFields(AccountResponse account, AccountProfileFields profile) {
        if (profile == null) return account;
        return users.updatePersonal(account.id(), account.email(), account.name(),
                profile.dateOfBirth(), profile.phone(), profile.address());
    }

    private void logAccountUpdate(String actor, String action, AccountResponse previous, AccountResponse updated) {
        var changed = new ArrayList<String>();
        if (!Objects.equals(previous.name(), updated.name())) changed.add("name");
        if (!Objects.equals(previous.email(), updated.email())) changed.add("email");
        if (!Objects.equals(previous.role(), updated.role())) changed.add("role");
        if (!Objects.equals(previous.status(), updated.status())) changed.add("status");
        if (!Objects.equals(previous.getDateOfBirth(), updated.getDateOfBirth())) changed.add("dateOfBirth");
        if (!Objects.equals(previous.getPhone(), updated.getPhone())) changed.add("phone");
        if (!Objects.equals(previous.getAddress(), updated.getAddress())) changed.add("address");
        if (!changed.isEmpty()) auditService.logAccountChange(actor, action, updated.id(), changed);
    }

    @Transactional(readOnly = true)
    public List<AlgorithmResponse> algorithms() {
        return algorithms.findAllByStatusNotOrderByTopicIdAscNameAsc(AlgorithmStatus.RETIRED).stream()
                .map(algorithm -> {
                    String id = algorithm.getId();
                    return new AlgorithmResponse(id, algorithm.getTopicId(), algorithm.getName(),
                            algorithm.getDifficulty(), algorithm.getStatus(),
                            LessonConfiguration.from(store.decode(algorithm.getConfig(), JsonNode.class)),
                            LessonPrerequisites.requiredBefore(id), LessonConfiguration.hasDifficultyPresets(id),
                            LessonConfiguration.hasScoreThresholds(id), LessonConfiguration.hasHints(id));
                }).toList();
    }


    public List<AlgorithmResponse> configure(Authentication a, String id, UpdateAlgorithmRequest v) {
        if (!store.catalog().isCurrent(id)) throw new ResourceNotFoundException();
        if (v.getStatus() == AlgorithmStatus.RETIRED)
            throw ApplicationException.validationFailed("Trạng thái bài học không hợp lệ.");
        if (v.getConfig().getPrerequisites().stream().anyMatch(lesson -> !store.catalog().isCurrent(lesson)))
            throw ApplicationException.validationFailed("Bài tiên quyết không còn thuộc danh mục hiện tại.");
        List<Integer> stars = v.getConfig().getStarThresholds();
        if (stars.get(0) >= stars.get(1) || stars.get(1) >= stars.get(2))
            throw ApplicationException.validationFailed("Ngưỡng điểm sao phải tăng dần.");
        Set<String> prerequisites = new HashSet<>(v.getConfig().getPrerequisites());
        if (prerequisites.size() != v.getConfig().getPrerequisites().size() || prerequisites.contains(id))
            throw ApplicationException.validationFailed("Điều kiện tiên quyết không hợp lệ.");
        var rules = new HashMap<String, Set<String>>();
        // Serialize configuration edits so concurrent requests cannot create a cycle together.
        var locked = algorithms.findAllByStatusNotOrderById(AlgorithmStatus.RETIRED);
        for (var row : locked) {
            String lesson = row.getId();
            var required = new HashSet<>(LessonPrerequisites.requiredBefore(lesson));
            var config = (Map<?, ?>) store.decode(row.getConfig());
            if (config.get("prerequisites") instanceof List<?> configured) {
                for (Object prerequisite : configured) required.add((String) prerequisite);
            }
            rules.put(lesson, required);
        }
        if (!rules.containsKey(id)) throw new ResourceNotFoundException();
        if (!rules.keySet().containsAll(prerequisites))
            throw ApplicationException.validationFailed("Bài tiên quyết không tồn tại.");
        var pending = new ArrayDeque<>(LessonPrerequisites.requiredBefore(id));
        pending.addAll(prerequisites);
        var visited = new HashSet<String>();
        while (!pending.isEmpty()) {
            String lesson = pending.removeFirst();
            if (lesson.equals(id)) throw ApplicationException.validationFailed("Cấu hình tạo vòng lặp bài tiên quyết.");
            if (visited.add(lesson)) pending.addAll(rules.getOrDefault(lesson, Set.of()));
        }
        locked.stream().filter(algorithm -> id.equals(algorithm.getId())).findFirst().orElseThrow(ResourceNotFoundException::new)
                .configure(v.getName().trim(), v.getDifficulty(), v.getStatus(), store.encode(v.getConfig()));
        auditService.log(actor(a), "algorithm.configure");
        return algorithms();
    }

    @Transactional(readOnly = true)
    public List<FeatureResponse> features() {
        return features.findAllByOrderByCategoryAscTitleAsc().stream()
                .map(feature -> new FeatureResponse(feature.getId(), feature.getCategory(), feature.getTitle(),
                        feature.getDescription(), feature.isEnabled())).toList();
    }


    public List<FeatureResponse> toggle(Authentication a, String id, UpdateFeatureRequest v) {
        features.findById(id).orElseThrow(ResourceNotFoundException::new).setEnabled(v.getEnabled());
        auditService.log(actor(a), "feature.configure");
        return features();
    }

    @Transactional(readOnly = true)
    public SystemSettingsResponse settings() {
        var setting = settings.findById(1).orElseThrow(ResourceNotFoundException::new);
        return new SystemSettingsResponse(setting.getPlatformName(), setting.isMaintenance(), store.decode(setting.getTopicNames(),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {}));
    }


    public SystemSettingsResponse settings(Authentication a, UpdateSettingsRequest v) {
        var setting = settings.findById(1).orElseThrow(ResourceNotFoundException::new);
        String topicNames = setting.getTopicNames();
        if (v.getTopicNames() != null) {
            var known = new HashSet<>(Set.of("array", "linked", "stack", "queue", "tree", "graph"));
            store.catalog().topics().forEach(topic -> known.add(topic.path("id").asText()));
            if (!known.containsAll(v.getTopicNames().keySet()))
                throw ApplicationException.validationFailed("Chủ đề không hợp lệ.");
            var names = new LinkedHashMap<String, String>();
            v.getTopicNames().forEach((id, name) -> names.put(id, name.trim()));
            topicNames = store.encode(names);
        }
        setting.update(v.getPlatformName().trim(), v.isMaintenance(), topicNames);
        auditService.log(actor(a), "settings.save");
        return settings();
    }

    @Transactional(readOnly = true)
    public AdminAnalyticsResponse analytics() {
        var counts = new AnalyticsCountsResponse(accounts.count(), classrooms.count(), assignments.count(), quizzes.count(),
                materials.count(), enrollments.count(), algorithms.count());
        var roles = accounts.countByRole().stream()
                .map(role -> new RoleCountResponse(role.getRole().value(), role.getTotal())).toList();
        var logs = auditEvents.findRecent(PageRequest.of(0, 50)).stream()
                .map(event -> new AuditLogResponse(event.getAction(), event.getCreatedAt().toInstant().toString(),
                        event.getActor(), event.getId(), event.getActorId(), event.getActorEmail(),
                        event.getTargetAccountId(), event.getTargetAccountName(), event.getTargetAccountEmail(),
                        event.getChangedFields() == null ? List.of() : List.of(event.getChangedFields().split(",")))).toList();
        return new AdminAnalyticsResponse(counts, roles, logs, true);
    }


    @Transactional(readOnly = true)
    public AdminExportResponse export() {
        return new AdminExportResponse(Instant.now().toString(), allUsers(), classes(), analytics(), settings());
    }

    @Transactional(readOnly = true)
    public List<ClassroomResponse> classes() {
        return classrooms.findAllByOrderByCreatedAtDesc().stream().map(store::classroom).toList();
    }


    @Override
    public ClassroomResponse createClass(Authentication a, SaveAdminClassroomRequest request) {
        return classroomService.saveAsAdmin(actor(a), null, request);
    }

    @Override
    public ClassroomResponse updateClass(Authentication a, String classId, SaveAdminClassroomRequest request) {
        return classroomService.saveAsAdmin(actor(a), classId, request);
    }

    @Override
    public void archiveClass(Authentication a, String classId) {
        classroomService.archive(actor(a), classId, true);
    }

    public List<ClassroomResponse> assignInstructor(
            Authentication a, String id, AssignInstructorRequest v) {
        classroomService.assignInstructor(actor(a), id, v.getInstructorId());
        return classes();
    }


    public List<ClassMemberResponse> enroll(Authentication a, String id, EnrollMemberRequest v) {
        var user = users.byIdForUpdate(v.getUserId());
        if (!UserRole.LEARNER.value().equals(user.role()) || !user.status().equals(UserStatus.ACTIVE.value()))
            throw ApplicationException.validationFailed("Chọn Learner đang hoạt động.");
        store.activeClassForWrite(id);
        enrollments.saveAndFlush(new Enrollment(store.id(), id, v.getUserId()));
        auditService.log(actor(a), "enrollment.create");
        return members(id);
    }

    @Transactional(readOnly = true)
    public List<ClassMemberResponse> members(String id) {
        return accounts.findClassMembers(id).stream()
                .map(member -> new ClassMemberResponse(member.getId(), member.getName(), member.getEmail())).toList();
    }


    public void unenroll(Authentication a, String id, String uid) {
        accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
        store.activeClassForWrite(id);
        var enrollment = enrollments.findByUserIdAndClassId(uid, id).orElseThrow(ResourceNotFoundException::new);
        enrollments.delete(enrollment);
        enrollments.flush();
        auditService.log(actor(a), "enrollment.remove");
    }
}
