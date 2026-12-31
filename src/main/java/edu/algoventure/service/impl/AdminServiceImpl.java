package edu.algoventure.service.impl;

import edu.algoventure.service.CatalogService;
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
import edu.algoventure.dto.response.AdminClassroomPage;
import edu.algoventure.dto.response.AdminUserPage;
import edu.algoventure.dto.response.AdminExportResponse;
import edu.algoventure.dto.response.AlgorithmResponse;
import edu.algoventure.dto.response.AnalyticsCountsResponse;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.dto.response.AuditLogResponse;
import edu.algoventure.dto.response.AuditLogPage;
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
import edu.algoventure.repository.LogSearch;
import edu.algoventure.repository.QuizRepository;
import edu.algoventure.repository.SystemSettingRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdminService;
import edu.algoventure.service.AdminInteractionLog;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.service.MaintenanceService;
import org.springframework.context.ApplicationEventPublisher;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import edu.algoventure.service.InsertionScoringConfigurations;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.PortalService;

import java.time.Instant;
import java.time.LocalDate;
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
    private static final String PLATFORM_NAME = "AlgoVenture";
    private static final ZoneOffset VIETNAM_OFFSET = ZoneOffset.ofHours(7);
    private final PortalService store;
    private final AuditService auditService;

    private final AccountService users;

    private final PasswordEncoder passwords;
    private final ClassroomRepository classrooms;
    private final ClassroomService classroomService;
    private final edu.algoventure.service.ClassroomNotices notices;
    private final EnrollmentRepository enrollments;

    private final AccountRepository accounts;
    private final AlgorithmRepository algorithms;
    private final InsertionScoringConfigurations scoring;
    private final AssignmentRepository assignments;
    private final AuditEventRepository auditEvents;
    private final AdminInteractionLog interactionLog;
    private final FeatureToggleRepository features;
    private final QuizRepository quizzes;
    private final SystemSettingRepository settings;
    private final ApplicationEventPublisher events;

    public String actor(Authentication a) {
        return users.idByEmail(a.getName());
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> allUsers() {
        return users.all();
    }

    @Override
    @Transactional(readOnly = true)
    public AdminUserPage userPage(int page, int size, String query, UserRole role) {
        var result = users.search(query, role, PageRequest.of(page, size));
        return new AdminUserPage(result.getContent(), page, size, result.getTotalElements(), result.getTotalPages());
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
        if (v.getUsername() != null) users.initializeUsername(id, v.getUsername());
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
        requireAdmin(a);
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
        events.publishEvent(new PasswordResetMail.DeactivationDelivery(user.email(), OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private String requireAdmin(Authentication authentication) {
        var account = users.byEmail(authentication.getName());
        if (!UserRole.ADMIN.value().equals(account.role()) || !UserStatus.ACTIVE.value().equals(account.status()))
            throw ApplicationException.accessDenied("Chỉ Admin đang hoạt động được thực hiện thao tác này.");
        return account.id();
    }

    public void reactivateUser(Authentication authentication, String id) {
        String actor = requireAdmin(authentication);
        var user = users.byIdForUpdate(id);
        if (UserStatus.ACTIVE.value().equals(user.status())) return;
        if (!UserStatus.DEACTIVATED.value().equals(user.status()))
            throw ApplicationException.validationFailed("Chỉ có thể kích hoạt lại tài khoản đã vô hiệu hóa.");
        users.updateStatus(id, UserStatus.ACTIVE);
        auditService.logAccountChange(actor, "user.reactivate", id, List.of("status"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClassroomResponse> roleDependencies(String userId) {
        var user = users.byId(userId);
        var rows = UserRole.INSTRUCTOR.value().equals(user.role())
                ? classrooms.findAllByInstructorIdOrderByCreatedAt(userId) : classrooms.enrolledClasses(userId);
        return rows.stream().map(store::classroom).toList();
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
                    "Giảng viên vẫn đứng tên lớp. Lưu trữ lớp vẫn giữ nguyên giảng viên.");
        }
        if (role != UserRole.LEARNER && enrollments.existsByUserId(id)) {
            throw rejectRoleChange(auditActor, id, previousRole, role,
                    "Học viên cần rời các lớp đã tham gia trước khi đổi vai trò.");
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
        var now = Instant.now();
        var open = new HashMap<String, Set<String>>();
        for (var row : assignments.openLessons(now)) {
            for (String lesson : CatalogService.currentLessons(row.getLesson()))
                open.computeIfAbsent(lesson, ignored -> new HashSet<>()).add(row.getAssignmentId());
        }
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
                            open.getOrDefault(id, Set.of()).size(), official, coefficients,
                            algorithm.getMaintenanceEstimatedEndAt(), algorithm.getSceneVersion(), algorithm.getMinimumSceneVersion());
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
        var configured = locked.stream().filter(algorithm -> id.equals(algorithm.getId())).findFirst().orElseThrow();
        if (v.getName() != null && !v.getName().equals(configured.getName()))
            throw ApplicationException.validationFailed("Không thể thay đổi tên bài học.",
                    Map.of("name", "Tên bài học chỉ để xem và không thể thay đổi."));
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
        var before = LessonConfiguration.from(store.decode(configured.getConfig(), JsonNode.class));
        var encoded = store.encode(v.getConfig());
        var after = LessonConfiguration.from(store.decode(encoded, JsonNode.class));
        var changes = new ArrayList<String>();
        if (configured.getStatus() != v.getStatus())
            changes.add("status=" + configured.getStatus().value() + ">" + v.getStatus().value());
        if (before.timeLimit() != after.timeLimit())
            changes.add("timeLimit=" + before.timeLimit() + ">" + after.timeLimit());
        if (before.hintsAllowed() != after.hintsAllowed())
            changes.add("hintsAllowed=" + before.hintsAllowed() + ">" + after.hintsAllowed());
        if (!Objects.equals(before.sortOrder(), after.sortOrder())) changes.add("sortOrder");
        if (!before.prerequisites().equals(after.prerequisites())) changes.add("prerequisites");
        if (!before.timeLimitsByDifficulty().equals(after.timeLimitsByDifficulty())) changes.add("timeLimitsByDifficulty");
        var difficulty = CollectionTrace.singleOperation(id) ? AlgorithmDifficulty.EASY : v.getDifficulty();
        if (configured.getDifficulty() != difficulty) changes.add("difficulty");
        scenes.configure(configured, v, changes);
        configured.configure(difficulty, v.getStatus(), encoded);
        auditService.logConfiguration(actor(a), "algorithm.configure", id, changes);
        return algorithms();
    }

    private final edu.algoventure.service.ClassroomScenes scenes;

    @Transactional(readOnly = true)
    public List<FeatureResponse> features() {
        return features.findAllByOrderByCategoryAscTitleAsc().stream()
                .map(feature -> new FeatureResponse(feature.getId(), feature.getCategory(), feature.getTitle(),
                        feature.getDescription(), feature.isEnabled())).toList();
    }


    public List<FeatureResponse> toggle(Authentication a, String id, UpdateFeatureRequest v) {
        var flag = features.findFirstById(id).orElseThrow(ResourceNotFoundException::new);
        if (flag.isEnabled() != v.getEnabled()) {
            auditService.logConfiguration(actor(a), "feature.configure", id,
                    List.of("enabled=" + flag.isEnabled() + ">" + v.getEnabled()));
            flag.setEnabled(v.getEnabled());
        }
        return features();
    }

    @Transactional(readOnly = true)
    public SystemSettingsResponse settings() {
        var setting = settings.findById(1).orElseThrow(ResourceNotFoundException::new);
        return new SystemSettingsResponse(PLATFORM_NAME, setting.isMaintenance(), store.decode(setting.getTopicNames(),
                new TypeReference<Map<String, String>>() {}), MaintenanceService.describe(setting), setting.getMaintenanceUpdatedBy());
    }

    public SystemSettingsResponse settings(Authentication authentication, UpdateSettingsRequest request) {
        String actor = requireAdmin(authentication);
        var setting = settings.lockById(1).orElseThrow(ResourceNotFoundException::new);
        if (request.getPlatformName() != null && !request.getPlatformName().equals(setting.getPlatformName())
                && !request.getPlatformName().equals(PLATFORM_NAME))
            throw ApplicationException.validationFailed("Không thể thay đổi tên nền tảng.", Map.of("platformName", "Tên nền tảng chỉ để xem."));
        if (request.getTopicNames() != null) {
            var known = new HashSet<>(Set.of("array", "linked", "stack", "queue", "tree", "graph"));
            store.catalog().topics().forEach(topic -> known.add(topic.path("id").asText()));
            if (!known.containsAll(request.getTopicNames().keySet()))
                throw ApplicationException.validationFailed("Chủ đề không hợp lệ.");
            var names = new LinkedHashMap<String, String>();
            request.getTopicNames().forEach((id, name) -> names.put(id, name.trim()));
            String encoded = store.encode(names);
            if (!Objects.equals(encoded, setting.getTopicNames())) {
                setting.updateTopics(encoded);
                auditService.log(actor, "settings.save");
            }
        }
        if (request.getMaintenance() != null) {
            boolean enabled = request.getMaintenance();
            String reason = request.getMaintenanceReason() == null ? setting.getMaintenanceReason() : request.getMaintenanceReason().strip();
            var endAt = request.getMaintenanceEstimatedEndAt();
            if (endAt != null) endAt = endAt.withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
            var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
            if (enabled && (reason == null || reason.isBlank()))
                throw ApplicationException.validationFailed("Vui lòng nhập lý do bảo trì.", Map.of("maintenanceReason", "Lý do bảo trì là thông tin bắt buộc."));
            if (enabled && endAt != null && !endAt.isAfter(now))
                throw ApplicationException.validationFailed("Giờ kết thúc dự kiến phải ở tương lai.", Map.of("maintenanceEstimatedEndAt", "Chọn thời điểm trong tương lai hoặc để trống."));
            boolean wasEnabled = setting.isMaintenance();
            if (enabled != wasEnabled || enabled && (!Objects.equals(reason, setting.getMaintenanceReason())
                    || !Objects.equals(endAt, setting.getMaintenanceEstimatedEndAt()))) {
                setting.updateMaintenance(enabled, reason, endAt, now, actor);
                if (enabled) notices.broadcast("Bảo trì hệ thống",reason+(endAt==null?"":" • "+endAt.atZoneSameInstant(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))));
                auditService.log(actor, enabled ? wasEnabled ? "maintenance.update" : "maintenance.enable" : "maintenance.disable");
            }
        } else if (request.getMaintenanceReason() != null || request.getMaintenanceEstimatedEndAt() != null) {
            throw ApplicationException.validationFailed("Cần gửi trạng thái bảo trì khi cập nhật thông tin bảo trì.");
        }
        return settings();
    }

    @Transactional(readOnly = true)
    public AdminAnalyticsResponse analytics() {
        var counts = new AnalyticsCountsResponse(accounts.count(), classrooms.count(), assignments.count(), quizzes.count(),
                enrollments.countLearnerEnrollments(), algorithms.countByStatusNot(AlgorithmStatus.RETIRED));
        var roles = accounts.countByRole().stream()
                .map(role -> new RoleCountResponse(role.getRole().value(), role.getTotal())).toList();
        var logs = auditLog(0, 50, null, null, null, null, List.of()).events();
        return new AdminAnalyticsResponse(counts, roles, logs, true, interactionLog.isConfigured(), auditEvents.recordedActions());
    }

    @Override
    @Transactional(readOnly = true)
    public AuditLogPage auditLog(int page, int size, LocalDate fromDate, LocalDate toDate, String kind,
                                 String query, List<String> matchingKinds) {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw ApplicationException.validationFailed("Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.");
        }
        var start = fromDate == null ? null : fromDate.atStartOfDay().atOffset(VIETNAM_OFFSET);
        var end = toDate == null || toDate.equals(LocalDate.MAX) ? null : toDate.plusDays(1).atStartOfDay().atOffset(VIETNAM_OFFSET);
        var entries = auditEvents.findEntries(start, end, Objects.toString(kind, ""), LogSearch.fold(query),
                matchingKinds == null || matchingKinds.isEmpty() ? List.of("") : matchingKinds,
                LogSearch.TRANSLATE_FROM, LogSearch.ASCII_LETTERS, PageRequest.of(page, size));
        var logs = entries.stream()
                .map(event -> new AuditLogResponse(event.getAction(), event.getCreatedAt().toInstant().toString(),
                        event.getActor(), event.getId(), event.getActorId(), event.getActorEmail(),
                        event.getTargetAccountId(), event.getTargetAccountName(), event.getTargetAccountEmail(),
                        auditFields(event.getAction(), event.getChangedFields()),
                        event.getPreviousRole(), event.getRequestedRole(), event.getSource(), event.getOutcome())).toList();
        return new AuditLogPage(logs, entries.hasNext());
    }

    private static List<String> auditFields(String action, String fields) {
        if (fields == null) return List.of();
        // A removal has exactly two fields. Everything after the first delimiter is free text.
        return "classroom.remove".equals(action) ? List.of(fields.split(",", 2)) : List.of(fields.split(","));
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
    @Transactional(readOnly = true)
    public AdminClassroomPage classPage(int page, int size) {
        var rows = classrooms.findAdminClasses(PageRequest.of(page, size));
        var items = rows.stream()
                .map(row -> new AdminClassroomPage.Item(store.classroom(row.getClassroom()), row.getInstructorName()))
                .toList();
        return new AdminClassroomPage(items, rows.getNumber(), rows.getTotalPages(), rows.getTotalElements());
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
        return assignments.findClassAssignments(List.of(classId)).stream().map(store::assignment).toList();
    }
}
