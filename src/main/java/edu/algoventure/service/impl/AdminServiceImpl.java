package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.dto.request.AssignInstructorRequest;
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
import edu.algoventure.service.AuditService;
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



  public AccountResponse createUser(Authentication a,   CreateUserRequest v) {
    if (v.getPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
      throw ApplicationException.validationFailed("Mật khẩu tối đa 72 byte UTF-8.");
    String id = store.id();
    users.create(
        id,
        v.getEmail().trim(),
        v.getName().trim(),
        passwords.encode(v.getPassword()),
        v.getRole(),
        v.getStatus());
    auditService.log(actor(a), "user.create");
    return users.byId(id);
  }


  public AccountResponse updateUser(Authentication a,  String id,   UpdateUserRequest v) {
    String auditActor = actor(a);
    // Lock every admin row in a stable order to preserve at least one active administrator.
    long activeAdminCount = users.lockAndCountActiveAdmins();
    var previous = users.byId(id);
    if (UserRole.ADMIN.value().equals(previous.role())
        && previous.status().equals(UserStatus.ACTIVE.value())
        && (v.getRole() != UserRole.ADMIN || v.getStatus() != UserStatus.ACTIVE)
        && activeAdminCount <= 1) throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
    if (v.getRole() != UserRole.INSTRUCTOR
        && classrooms.existsByInstructorId(id))
      throw ApplicationException.validationFailed("Hãy chuyển các lớp cho giảng viên khác trước khi đổi vai trò.");
    if (v.getRole() != UserRole.LEARNER
        && enrollments.existsByUserId(id)) throw ApplicationException.validationFailed("Hãy gỡ đăng ký lớp trước khi đổi vai trò học viên.");
    users.updateProfile(id, v.getName().trim(), v.getRole(), v.getStatus());
    auditService.log(auditActor, "user.update");
    return users.byId(id);
  }

  /** Changes status only; account, enrolment and audit data are deliberately retained. */
  public void deactivateUser(Authentication a, String id) {
    String auditActor = actor(a);
    long activeAdminCount = users.lockAndCountActiveAdmins();
    var user = users.byId(id);
    if (UserRole.ADMIN.value().equals(user.role())
        && user.status().equals(UserStatus.ACTIVE.value())
        && activeAdminCount <= 1) {
      throw ApplicationException.validationFailed("Phải giữ ít nhất một Admin đang hoạt động.");
    }
    if (!user.status().equals(UserStatus.DEACTIVATED.value())) {
      users.updateProfile(id, user.name(), UserRole.fromValue(user.role()), UserStatus.DEACTIVATED);
      auditService.log(auditActor, "user.deactivate");
    }
  }

  public AccountResponse updateMyProfile(Authentication a, UpdatePersonalProfileRequest v) {
    String id = actor(a);
    var updated = users.updatePersonal(id, v.getEmail(), v.getName(), v.getDateOfBirth(), v.getPhone(), v.getAddress());
    auditService.log(id, "admin.profile.update");
    return updated;
  }

  public AccountResponse updateLearnerProfile(Authentication a, String learnerId, UpdatePersonalProfileRequest v) {
    String actor = actor(a);
    var learner = users.byId(learnerId);
    if (!UserRole.LEARNER.value().equals(learner.role())) throw new ResourceNotFoundException();
    var updated = users.updatePersonal(learnerId, v.getEmail(), v.getName(), v.getDateOfBirth(), v.getPhone(), v.getAddress());
    auditService.log(actor, "learner.profile.update");
    return updated;
  }

  @Transactional(readOnly = true)
  public List<AlgorithmResponse> algorithms() {
    return algorithms.findAllByStatusNotOrderByTopicIdAscNameAsc(AlgorithmStatus.RETIRED).stream()
        .map(algorithm -> new AlgorithmResponse(algorithm.getId(), algorithm.getTopicId(), algorithm.getName(),
            algorithm.getDifficulty(), algorithm.getStatus(), store.decode(algorithm.getConfig()))).toList();
  }


  public List<AlgorithmResponse> configure(Authentication a,  String id,   UpdateAlgorithmRequest v) {
    if (!store.catalog().isCurrent(id)) throw new ResourceNotFoundException();
    if (v.getStatus() == AlgorithmStatus.RETIRED) throw ApplicationException.validationFailed("Trạng thái bài học không hợp lệ.");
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


  public List<FeatureResponse> toggle(Authentication a,  String id,   UpdateFeatureRequest v) {
    features.findById(id).orElseThrow(ResourceNotFoundException::new).setEnabled(v.getEnabled());
    auditService.log(actor(a), "feature.configure");
    return features();
  }

  @Transactional(readOnly = true)
  public SystemSettingsResponse settings() {
    var setting = settings.findById(1).orElseThrow(ResourceNotFoundException::new);
    return new SystemSettingsResponse(setting.getPlatformName(), setting.isMaintenance());
  }


  public SystemSettingsResponse settings(Authentication a,   UpdateSettingsRequest v) {
    settings.findById(1).orElseThrow(ResourceNotFoundException::new).update(v.getPlatformName().trim(), v.isMaintenance());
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
            event.getActor())).toList();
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


  public List<ClassroomResponse> assignInstructor(
      Authentication a,  String id,   AssignInstructorRequest v) {
    var instructor = users.byId(v.getInstructorId());
    if (!UserRole.INSTRUCTOR.value().equals(instructor.role()) || !instructor.status().equals(UserStatus.ACTIVE.value()))
      throw ApplicationException.validationFailed("Chọn Instructor đang hoạt động.");
    var classroom = classrooms.findById(id).orElseThrow(ResourceNotFoundException::new);
    classroom.assignInstructor(v.getInstructorId());
    classrooms.saveAndFlush(classroom);
    auditService.log(actor(a), "classroom.assign-instructor");
    return classes();
  }



  public List<ClassMemberResponse> enroll(Authentication a,  String id,   EnrollMemberRequest v) {
    var user = users.byId(v.getUserId());
    if (!UserRole.LEARNER.value().equals(user.role()) || !user.status().equals(UserStatus.ACTIVE.value()))
      throw ApplicationException.validationFailed("Chọn Learner đang hoạt động.");
    if (!classrooms.existsById(id)) throw new ResourceNotFoundException();
    enrollments.saveAndFlush(new Enrollment(store.id(), id, v.getUserId()));
    auditService.log(actor(a), "enrollment.create");
    return members(id);
  }

  @Transactional(readOnly = true)
  public List<ClassMemberResponse> members( String id) {
    return accounts.findClassMembers(id).stream()
        .map(member -> new ClassMemberResponse(member.getId(), member.getName(), member.getEmail())).toList();
  }



  public void unenroll(Authentication a,  String id,  String uid) {
    var enrollment = enrollments.findByUserIdAndClassId(uid, id).orElseThrow(ResourceNotFoundException::new);
    enrollments.delete(enrollment);
    enrollments.flush();
    auditService.log(actor(a), "enrollment.remove");
  }
}
