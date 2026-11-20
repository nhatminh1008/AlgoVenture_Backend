package edu.algoventure.service.impl;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.enums.AlgorithmDifficulty;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.OfficialLessonResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.type.TypeReference;
import edu.algoventure.dto.request.AccountProfileFields;
import edu.algoventure.dto.request.CreateUserRequest;
import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.dto.request.UpdateFeatureRequest;
import edu.algoventure.dto.request.UpdateAdminProfileRequest;
import edu.algoventure.dto.request.UpdateSettingsRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.AdminAnalyticsResponse;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.AnalyticsCountsResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AuditLogResponse;
import edu.algoventure.dto.response.ClassMemberResponse;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.dto.response.FeatureResponse;
import edu.algoventure.dto.response.InsertionScoringVersion;
import edu.algoventure.dto.response.RoleCountResponse;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationError;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Account;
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
import edu.algoventure.cache.VersionedCache;
import edu.algoventure.service.InsertionScoringConfigurations;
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
    private final InsertionScoringConfigurations scoring;
    private final AssignmentRepository assignments;
    private final AuditEventRepository auditEvents;
    private final FeatureToggleRepository features;
    private final MaterialRepository materials;
    private final QuizRepository quizzes;
    private final SystemSettingRepository settings;
    private final VersionedCache cache;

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


    public void lockUser(Authentication a, String id) {
        long activeAdminCount = users.lockAndCountActiveAdmins();
        var user = users.byIdForUpdate(id);
        String auditActor = actor(a);
        if (auditActor.equals(id)) {
            throw ApplicationException.validationFailed("Bạn không thể tự khóa tài khoản của mình.");
        }
        if (!UserStatus.ACTIVE.value().equals(user.status())) return;
        if (UserRole.ADMIN.value().equals(user.role()) && activeAdminCount <= 1) {
            throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
        }
        users.updateStatus(id, UserStatus.SUSPENDED);
        auditService.logAccountChange(auditActor, "user.lock", id, List.of("status"));
    }

    public void unlockUser(Authentication a, String id) {
        var user = users.byIdForUpdate(id);
        if (UserStatus.ACTIVE.value().equals(user.status())) return;
        if (!UserStatus.SUSPENDED.value().equals(user.status())) {
            throw ApplicationException.validationFailed("Chỉ có thể mở khóa tài khoản đang tạm khóa.");
        }
        users.updateStatus(id, UserStatus.ACTIVE);
        auditService.logAccountChange(actor(a), "user.unlock", id, List.of("status"));
    }

    public void deactivateUser(Authentication a, String id) {
        long activeAdminCount = users.lockAndCountActiveAdmins();
        var user = users.byIdForUpdate(id);
        String auditActor = actor(a);
        if (auditActor.equals(id)) {
            throw ApplicationException.validationFailed("Bạn không thể tự vô hiệu hóa tài khoản của mình.");
        }
        if (UserStatus.DEACTIVATED.value().equals(user.status())) return;
        if (UserStatus.ACTIVE.value().equals(user.status()) && UserRole.ADMIN.value().equals(user.role())
                && activeAdminCount <= 1) {
            throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
        }
        users.updateStatus(id, UserStatus.DEACTIVATED);
        auditService.logAccountChange(auditActor, "user.deactivate", id, List.of("status"));
    }

    @Transactional(noRollbackFor = RoleChangeRejected.class)
    public AccountResponse changeUserRole(Authentication a, String id, UserRole role) {
        var actor = users.byEmail(a.getName());
        String auditActor = actor.id();
        if (auditActor.equals(id)) {
            throw rejectRoleChange(auditActor, id, UserRole.fromValue(actor.role()), role,
                    "Bạn không thể tự thay đổi vai trò của mình.");
        }
        if (role != UserRole.LEARNER && role != UserRole.INSTRUCTOR) {
            var previousRole = accounts.findById(id).map(Account::getRole).orElse(null);
            throw rejectRoleChange(auditActor, id, previousRole, role,
                    "Chỉ có thể chuyển sang vai trò học viên hoặc giảng viên.");
        }

        var previous = users.byIdForUpdate(id);
        var previousRole = UserRole.fromValue(previous.role());
        if (previousRole != UserRole.LEARNER && previousRole != UserRole.INSTRUCTOR) {
            throw rejectRoleChange(auditActor, id, previousRole, role,
                    "Chỉ có thể đổi vai trò của học viên và giảng viên.");
        }
        if (previousRole == role) return previous;
        if (role != UserRole.INSTRUCTOR && classrooms.existsByInstructorId(id)) {
            throw rejectRoleChange(auditActor, id, previousRole, role,
                    "Hãy chuyển các lớp cho giảng viên khác trước khi đổi vai trò.");
        }
        if (role != UserRole.LEARNER && enrollments.existsByUserId(id)) {
            throw rejectRoleChange(auditActor, id, previousRole, role,
                    "Hãy gỡ đăng ký lớp trước khi đổi vai trò học viên.");
        }
        var updated = users.changeRole(id, role);
        auditService.logRoleChange(auditActor, id, previousRole, role, AuditOutcome.SUCCESS);
        return updated;
    }

    private RoleChangeRejected rejectRoleChange(String actor, String target, UserRole previous, UserRole requested,
                                               String message) {
        // These checks run before any role update, so the transaction can retain the rejection audit.
        if (previous != null) {
            auditService.logRoleChange(actor, target, previous, requested, AuditOutcome.REJECTED);
        }
        return new RoleChangeRejected(message);
    }

    private static final class RoleChangeRejected extends ApplicationException {
        RoleChangeRejected(String message) {
            super(ApplicationError.VALIDATION_FAILED, message);
        }
    }

    public AccountResponse updateMyProfile(Authentication a, UpdateAdminProfileRequest v) {
        String id = actor(a);
        var previous = users.byIdForUpdate(id);
        var updated = users.updatePersonal(id, v.email(), v.name(), v.dateOfBirth(), v.phone(), v.address());
        logAccountUpdate(id, "admin.profile.update", previous, updated);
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
                    var config = LessonConfiguration.from(store.decode(algorithm.getConfig(), JsonNode.class));
                    boolean insertion = InsertionScoringConfigurations.LESSON.equals(id);
                    var coefficients = insertion ? scoring.forEditor(config.starThresholds()) : null;
                    boolean official = insertion || OfficialLessonResult.supports(id);
                    return new AlgorithmResponse(id, algorithm.getTopicId(), algorithm.getName(),
                            algorithm.getDifficulty(), algorithm.getStatus(), config,
                            LessonPrerequisites.requiredBefore(id), LessonConfiguration.hasDifficultyPresets(id), LessonConfiguration.hasDifficultyTimeLimits(id),
                            LessonConfiguration.hasScoreThresholds(id), LessonConfiguration.hasHints(id),
                            official, coefficients);
                }).toList();
    }


    @Override
    @Transactional(readOnly = true)
    public List<InsertionScoringVersion> scoringHistory(String lesson, Long beforeVersion) {
        if (!InsertionScoringConfigurations.LESSON.equals(lesson)) throw new ResourceNotFoundException();
        return scoring.history(beforeVersion);
    }

    public List<AlgorithmResponse> configure(Authentication a, String id, UpdateAlgorithmRequest v) {
        if (!store.catalog().isCurrent(id)) throw new ResourceNotFoundException();
        if (v.getStatus() == AlgorithmStatus.RETIRED)
            throw ApplicationException.validationFailed("Trạng thái bài học không hợp lệ.");
        if (v.getConfig().getPrerequisites().stream().anyMatch(lesson -> !store.catalog().isCurrent(lesson)))
            throw ApplicationException.validationFailed("Bài tiên quyết không còn thuộc danh mục hiện tại.");
        if (v.getScoring() != null)
            throw ApplicationException.validationFailed("Cách tính điểm và sao được áp dụng chung cho mọi bài.");
        var previousThresholds = v.getConfig().getStarThresholds();
        if (previousThresholds != null && (previousThresholds.size() != 3 || previousThresholds.stream().anyMatch(Objects::isNull)
                || previousThresholds.get(0) <= 0 || previousThresholds.get(0) >= previousThresholds.get(1)
                || previousThresholds.get(1) >= previousThresholds.get(2)))
            throw ApplicationException.validationFailed("Ngưỡng sao cũ không hợp lệ.");
        if (!LessonConfiguration.hasDifficultyTimeLimits(id) && !v.getConfig().getTimeLimitsByDifficulty().isEmpty())
            throw ApplicationException.validationFailed("Bài học này có một giới hạn thời gian chung.");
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
                .configure(v.getName().trim(), CollectionTrace.singleOperation(id) ? AlgorithmDifficulty.EASY : v.getDifficulty(),
                        v.getStatus(), store.encode(v.getConfig()));
        String actorId = actor(a);
        auditService.log(actorId, "algorithm.configure");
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
        return cache.value("settings","portal-settings",SystemSettingsResponse.class, () -> {
        var setting = settings.findById(1).orElseThrow(ResourceNotFoundException::new);
        return new SystemSettingsResponse(setting.getPlatformName(), setting.isMaintenance(), store.decode(setting.getTopicNames(),
                new TypeReference<Map<String, String>>() {
                }));
        });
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
                materials.count(), enrollments.countLearnerEnrollments(), algorithms.count());
        var roles = accounts.countByRole().stream()
                .map(role -> new RoleCountResponse(role.getRole().value(), role.getTotal())).toList();
        var logs = auditEvents.findRecent(PageRequest.of(0, 50)).stream()
                .map(event -> new AuditLogResponse(event.getAction(), event.getCreatedAt().toInstant().toString(),
                        event.getActor(), event.getId(), event.getActorId(), event.getActorEmail(),
                        event.getTargetAccountId(), event.getTargetAccountName(), event.getTargetAccountEmail(),
                        event.getChangedFields() == null ? List.of() : List.of(event.getChangedFields().split(",")),
                        event.getPreviousRole(), event.getRequestedRole(), event.getSource(), event.getOutcome())).toList();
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
    public ClassroomResponse setClassLocked(Authentication a, String id, boolean locked) {
        return classroomService.setLocked(actor(a), id, locked);
    }

    @Transactional(readOnly = true)
    public List<ClassMemberResponse> members(String id) {
        return accounts.findClassMembers(id).stream()
                .map(member -> new ClassMemberResponse(member.getId(), member.getName(), member.getEmail())).toList();
    }

    @Transactional(readOnly = true)
    public List<AssignmentResponse> challengeSets(String classId) {
        if (!classrooms.existsById(classId)) throw new ResourceNotFoundException();
        return assignments.findAllByClassIdInOrderByTitle(List.of(classId)).stream().map(store::assignment).toList();
    }
}
