package edu.algoventure.service;
import edu.algoventure.repository.JdbcValues;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Account;
import edu.algoventure.model.UserStatus;
import edu.algoventure.repository.AdminRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.persistence.entity.EnrollmentEntity;
import edu.algoventure.persistence.repository.ClassroomJpaRepository;
import edu.algoventure.persistence.repository.EnrollmentJpaRepository;
import edu.algoventure.service.GameService;
import edu.algoventure.service.PortalService;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdminDtos.*;
import static edu.algoventure.dto.PortalDtos.*;

@org.springframework.stereotype.Service
@Transactional
public class AdminServiceImpl implements AdminService {
  private final AdminRepository repository;
  private final PortalService store;

  private final UserRepository users;

  private final PasswordEncoder passwords;
  private final ClassroomJpaRepository classrooms;
  private final EnrollmentJpaRepository enrollments;

  public AdminServiceImpl(PortalService store, UserRepository users, PasswordEncoder passwords, AdminRepository repository, ClassroomJpaRepository classrooms, EnrollmentJpaRepository enrollments) { this.repository = repository;
    this.store = store;
    this.users = users;
    this.passwords = passwords;
    this.classrooms = classrooms;
    this.enrollments = enrollments;
  }

  public String actor(Authentication a) {
    return users.byEmail(a.getName()).id();
  }

  @Transactional(readOnly = true)
  public Object allUsers() {
    return users.all();
  }

  
  
  public Object createUser(Authentication a,   CreateUser v) {
    if (v.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
      throw ApiException.bad("Mật khẩu tối đa 72 byte UTF-8.");
    String id = store.id();
    users.create(
        id,
        v.email().trim(),
        v.name().trim(),
        passwords.encode(v.password()),
        v.role(),
        v.status());
    store.audit(actor(a), "user.create");
    return users.byId(id);
  }

  
  public Object updateUser(Authentication a,  String id,   UpdateUser v) {
    String auditActor = actor(a);
    // Lock every admin row in a stable order to preserve at least one active administrator.
    long activeAdminCount = users.lockAndCountActiveAdmins();
    var previous = users.byId(id);
    if (previous.role().equals("admin")
        && previous.status().equals(UserStatus.ACTIVE.value())
        && (!v.role().equals("admin") || !v.status().equals(UserStatus.ACTIVE.value()))
        && activeAdminCount <= 1) throw ApiException.bad("Phải giữ ít nhất một Admin đang hoạt động.");
    if (!v.role().equals("instructor")
        && repository.findUpdateUser3( Integer.class, id)
            > 0)
      throw ApiException.bad("Hãy chuyển các lớp cho giảng viên khác trước khi đổi vai trò.");
    if (!v.role().equals("learner")
        && repository.findUpdateUser4( Integer.class, id)
            > 0) throw ApiException.bad("Hãy gỡ đăng ký lớp trước khi đổi vai trò học viên.");
    users.updateProfile(id, v.name().trim(), v.role(), v.status());
    store.audit(auditActor, "user.update");
    return users.byId(id);
  }

  /** Changes status only; account, enrolment and audit data are deliberately retained. */
  public void deactivateUser(Authentication a, String id) {
    String auditActor = actor(a);
    long activeAdminCount = users.lockAndCountActiveAdmins();
    var user = users.byId(id);
    if (user.role().equals("admin")
        && user.status().equals(UserStatus.ACTIVE.value())
        && activeAdminCount <= 1) {
      throw ApiException.bad("Phải giữ ít nhất một Admin đang hoạt động.");
    }
    if (!user.status().equals(UserStatus.DEACTIVE.value())) {
      users.updateProfile(id, user.name(), user.role(), UserStatus.DEACTIVE.value());
      store.audit(auditActor, "user.deactivate");
    }
  }

  public Object updateMyProfile(Authentication a, PersonalProfile v) {
    String id = actor(a);
    var updated = users.updatePersonal(id, v.email(), v.name());
    store.audit(id, "admin.profile.update");
    return updated;
  }

  public Object updateLearnerProfile(Authentication a, String learnerId, PersonalProfile v) {
    String actor = actor(a);
    var learner = users.byId(learnerId);
    if (!learner.role().equals("learner")) throw ApiException.missing();
    var updated = users.updatePersonal(learnerId, v.email(), v.name());
    store.audit(actor, "learner.profile.update");
    return updated;
  }

  @Transactional(readOnly = true)
  public Object algorithms() {
    return repository.findAlgorithms(
            (r, n) ->
                store.map(
                    "id",
                    r.getString("id"),
                    "topicId",
                    r.getString("topic_id"),
                    "name",
                    r.getString("name"),
                    "difficulty",
                    r.getString("difficulty"),
                    "status",
                    r.getString("status"),
                    "config",
                    store.decode(r.getString("config"))));
  }

  
  public Object configure(Authentication a,  String id,   Algorithm v) {
    if (!store.catalog().isCurrent(id)) throw ApiException.missing();
    if (v.config().prerequisites().stream().anyMatch(lesson -> !store.catalog().isCurrent(lesson)))
      throw ApiException.bad("Bài tiên quyết không còn thuộc danh mục hiện tại.");
    List<Integer> stars = v.config().starThresholds();
    if (stars.get(0) >= stars.get(1) || stars.get(1) >= stars.get(2))
      throw ApiException.bad("Ngưỡng điểm sao phải tăng dần.");
    Set<String> prerequisites = new HashSet<>(v.config().prerequisites());
    if (prerequisites.size() != v.config().prerequisites().size() || prerequisites.contains(id))
      throw ApiException.bad("Điều kiện tiên quyết không hợp lệ.");
    var rules = new HashMap<String, Set<String>>();
    // Serialize configuration edits so concurrent requests cannot create a cycle together.
    for (var row : repository.findConfigure()) {
      String lesson = (String) row.get("id");
      var required = new HashSet<>(GameService.prerequisites(lesson));
      var config = (Map<?, ?>) store.decode((String) row.get("config"));
      if (config.get("prerequisites") instanceof List<?> configured) {
        for (Object prerequisite : configured) required.add((String) prerequisite);
      }
      rules.put(lesson, required);
    }
    if (!rules.containsKey(id)) throw ApiException.missing();
    if (!rules.keySet().containsAll(prerequisites))
      throw ApiException.bad("Bài tiên quyết không tồn tại.");
    var pending = new ArrayDeque<>(GameService.prerequisites(id));
    pending.addAll(prerequisites);
    var visited = new HashSet<String>();
    while (!pending.isEmpty()) {
      String lesson = pending.removeFirst();
      if (lesson.equals(id)) throw ApiException.bad("Cấu hình tạo vòng lặp bài tiên quyết.");
      if (visited.add(lesson)) pending.addAll(rules.getOrDefault(lesson, Set.of()));
    }
    if (repository.updateConfigure(
                v.name().trim(),
                v.difficulty(),
                v.status(),
                store.encode(v.config()),
                id)
        != 1) throw ApiException.missing();
    store.audit(actor(a), "algorithm.configure");
    return algorithms();
  }

  @Transactional(readOnly = true)
  public Object features() {
    return repository.findFeatures(
            (r, n) ->
                store.map(
                    "id",
                    r.getString("id"),
                    "category",
                    r.getString("category"),
                    "title",
                    r.getString("title"),
                    "description",
                    r.getString("description"),
                    "enabled",
                    r.getBoolean("enabled")));
  }

  
  public Object toggle(Authentication a,  String id,   Feature v) {
    if (repository.updateToggle( v.enabled(), id) != 1)
      throw ApiException.missing();
    store.audit(actor(a), "feature.configure");
    return features();
  }

  @Transactional(readOnly = true)
  public Object settings() {
    return repository.findSettings(
            (r, n) ->
                store.map(
                    "platformName",
                    r.getString("platform_name"),
                    "maintenance",
                    r.getBoolean("maintenance")))
        .getFirst();
  }

  
  public Object settings(Authentication a,   Settings v) {
    repository.updateSettings(
            v.platformName().trim(),
            v.maintenance());
    store.audit(actor(a), "settings.save");
    return settings();
  }

  @Transactional(readOnly = true)
  public Object analytics() {
    var counts =
        store.map(
            "users",
            count("app_users"),
            "classrooms",
            count("classrooms"),
            "assignments",
            count("assignments"),
            "quizzes",
            count("quizzes"),
            "materials",
            count("materials"),
            "enrollments",
            count("enrollments"),
            "algorithms",
            count("algorithms"));
    return store.map(
        "counts",
        counts,
        "roles",
        repository.findAnalytics(
                (r, n) -> store.map("name", r.getString("role"), "value", r.getLong("total"))),
        "logs",
        repository.findAnalytics2(
                (r, n) ->
                    store.map(
                        "action",
                        r.getString("action"),
                        "createdAt",
                        JdbcValues.timestamp(r, "created_at"),
                        "actor",
                        r.getString("name"))),
        "learningResultsAvailable",
        true);
  }

  public long count(String table) {
    return repository.findCount(table);
  }

  @Transactional(readOnly = true)
  public Object export() {
    return store.map(
        "exportedAt",
        java.time.Instant.now().toString(),
        "users",
        allUsers(),
        "classrooms",
        classes(),
        "analytics",
        analytics(),
        "settings",
        settings());
  }

  @Transactional(readOnly = true)
  public Object classes() {
    return repository.findClasses( (r, n) -> store.classroom(r));
  }

  
  public Object assignInstructor(
      Authentication a,  String id,   AssignInstructor v) {
    var instructor = users.byId(v.instructorId());
    if (!instructor.role().equals("instructor") || !instructor.status().equals(UserStatus.ACTIVE.value()))
      throw ApiException.bad("Chọn Instructor đang hoạt động.");
    var classroom = classrooms.findById(id).orElseThrow(ApiException::missing);
    classroom.assignInstructor(v.instructorId());
    classrooms.saveAndFlush(classroom);
    store.audit(actor(a), "classroom.assign-instructor");
    return classes();
  }

  
  
  public Object enroll(Authentication a,  String id,   Enrollment v) {
    var user = users.byId(v.userId());
    if (!user.role().equals("learner") || !user.status().equals(UserStatus.ACTIVE.value()))
      throw ApiException.bad("Chọn Learner đang hoạt động.");
    if (!classrooms.existsById(id)) throw ApiException.missing();
    enrollments.saveAndFlush(new EnrollmentEntity(store.id(), id, v.userId()));
    store.audit(actor(a), "enrollment.create");
    return members(id);
  }

  @Transactional(readOnly = true)
  public Object members( String id) {
    return repository.findMembers(
            (r, n) ->
                store.map(
                    "id",
                    r.getString("id"),
                    "name",
                    r.getString("name"),
                    "email",
                    r.getString("email")),
            id);
  }

  
  
  public void unenroll(Authentication a,  String id,  String uid) {
    var enrollment = enrollments.findByUserIdAndClassId(uid, id).orElseThrow(ApiException::missing);
    enrollments.delete(enrollment);
    enrollments.flush();
    store.audit(actor(a), "enrollment.remove");
  }
}
