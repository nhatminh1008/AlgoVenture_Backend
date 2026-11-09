package edu.algoventure.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Catalog;
import edu.algoventure.persistence.entity.AuditEventEntity;
import edu.algoventure.persistence.entity.AssignmentEntity;
import edu.algoventure.persistence.entity.QuizEntity;
import edu.algoventure.persistence.entity.QuizMaterialEntity;
import edu.algoventure.persistence.repository.AuditEventJpaRepository;
import edu.algoventure.persistence.repository.AssignmentJpaRepository;
import edu.algoventure.persistence.repository.QuizJpaRepository;
import edu.algoventure.persistence.repository.QuizMaterialJpaRepository;
import edu.algoventure.repository.PortalRepository;
import edu.algoventure.repository.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static edu.algoventure.dto.PortalDtos.*;

@Service
@Transactional
public class PortalServiceImpl implements PortalService {
  private final PortalRepository db;
  private final AuditEventJpaRepository auditEvents;
  private final AssignmentJpaRepository assignments;
  private final QuizJpaRepository quizzes;
  private final QuizMaterialJpaRepository quizMaterials;
  private final ObjectMapper json;
  private final Catalog catalog;

  public PortalServiceImpl(
      PortalRepository db,
      AuditEventJpaRepository auditEvents,
      AssignmentJpaRepository assignments,
      QuizJpaRepository quizzes,
      QuizMaterialJpaRepository quizMaterials,
      ObjectMapper json,
      Catalog catalog) {
    this.db = db;
    this.auditEvents = auditEvents;
    this.assignments = assignments;
    this.quizzes = quizzes;
    this.quizMaterials = quizMaterials;
    this.json = json;
    this.catalog = catalog;
  }

  @Override
  public Catalog catalog() { return catalog; }

  @Override
  public String id() { return UUID.randomUUID().toString(); }

  @Override
  public String encode(Object value) {
    try { return json.writeValueAsString(value); }
    catch (Exception ex) { throw new IllegalStateException(ex); }
  }

  @Override
  public Object decode(String value) {
    try { return json.readValue(value, Object.class); }
    catch (Exception ex) { throw new IllegalStateException(ex); }
  }

  @Override
  public Map<String, Object> map(Object... pairs) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
    return result;
  }

  @Override
  public void audit(String actor, String action) {
    auditEvents.save(new AuditEventEntity(id(), actor, action));
  }

  @Override
  public Map<String, Object> classroom(ResultSet r) throws SQLException {
    return map("id", r.getString("id"), "inviteCode", r.getString("invite_code"),
        "instructorId", r.getString("instructor_id"), "name", r.getString("name"),
        "description", r.getString("description"), "topicId", r.getString("topic_id"),
        "level", r.getString("level"), "createdAt", JdbcValues.timestamp(r, "created_at"));
  }

  @Override
  public Map<String, Object> ownedClass(String classId, String owner) {
    return db.findOwnedClass((r, n) -> classroom(r), classId, owner)
        .stream().findFirst().orElseThrow(ApiException::missing);
  }

  @Override
  public Map<String, Object> assignment(ResultSet r) throws SQLException {
    return map("id", r.getString("id"), "classId", r.getString("class_id"),
        "title", r.getString("title"), "description", r.getString("description"),
        "status", r.getString("status"), "due", Objects.toString(r.getDate("due"), ""),
        "lessonIds", decode(r.getString("lesson_ids")), "lessonConfigs", decode(r.getString("lesson_configs")));
  }

  @Override
  public Map<String, Object> quiz(ResultSet r) throws SQLException {
    String quizId = r.getString("id");
    return map("id", quizId, "classId", r.getString("class_id"),
        "title", r.getString("title"), "description", r.getString("description"),
        "status", r.getString("status"), "due", Objects.toString(r.getDate("due"), ""),
        "questions", decode(r.getString("questions")),
        "createdAt", JdbcValues.timestamp(r, "created_at"),
        "updatedAt", JdbcValues.timestamp(r, "updated_at"),
        "materialIds", db.findQuiz((x, n) -> x.getString(1), quizId));
  }

  @Override
  public Map<String, Object> state(String owner) {
    return map("classes", db.findState((r, n) -> classroom(r), owner),
        "assignments", db.findState2((r, n) -> assignment(r), owner),
        "quizzes", db.findState3((r, n) -> quiz(r), owner),
        "students", db.findState4((r, n) -> student(r.getString("id"), r.getString("user_id"),
            r.getString("class_id"), r.getString("name"), r.getString("email")), owner));
  }

  @Override
  public Map<String, Object> student(String enrollmentId, String uid, String cid, String name, String email) {
    var scores = db.findStudent((r, n) -> r.getInt("best"), cid, uid);
    Double score = scores.isEmpty() ? null : scores.stream().mapToInt(Integer::intValue).average().orElse(0);
    int required = 0, finished = 0;
    for (var assignment : db.findStudent2((r, n) -> assignment(r), cid)) {
      required += ((java.util.List<?>) assignment.get("lessonIds")).size();
      var assigned = (java.util.List<?>) assignment.get("lessonIds");
      finished += db.findStudent3((r, n) -> r.getString(1), assignment.get("id"), uid)
          .stream().filter(assigned::contains).count();
    }
    return map("id", enrollmentId, "classId", cid, "name", name, "email", email,
        "score", score == null ? null : Math.round(score), "quizzesSubmitted", scores.size(),
        "completedLessons", finished, "assignedLessons", required,
        "progressPercent", required == 0 ? null : Math.round(finished * 100.0 / required));
  }

  @Override
  public Map<String, Object> saveClass(String owner, String classId, Classroom v) {
    catalog.lessons(v.topicId());
    if (classId != null) {
      var existing = ownedClass(classId, owner);
      if (!existing.get("topicId").equals(v.topicId())
          && db.findSaveClass(Integer.class, classId, classId) > 0)
        throw ApiException.bad("Lớp đã có bộ bài nên không thể đổi chủ đề.");
      db.updateSaveClass(v.name().trim(), v.name().trim().toLowerCase(Locale.ROOT),
          v.description().trim(), v.topicId(), v.level(), classId);
    } else {
      classId = id();
      db.updateSaveClass2(classId, owner, v.name().trim(), v.name().trim().toLowerCase(Locale.ROOT),
          v.description().trim(), v.topicId(), v.level(),
          classId.replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT));
    }
    audit(owner, "classroom.save");
    return ownedClass(classId, owner);
  }

  @Override
  public Map<String, Object> learnerAssignment(String uid, String id, String lesson) {
    var rows = db.findLearnerAssignment((r, n) -> assignment(r), id, uid);
    if (rows.isEmpty()) throw ApiException.missing();
    var item = rows.getFirst();
    if (!((List<?>) item.get("lessonIds")).contains(lesson)) throw ApiException.missing();
    String due = Objects.toString(item.get("due"), "");
    if (!due.isEmpty() && java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
        .isAfter(java.time.LocalDate.parse(due)))
      throw ApiException.bad("Bài giao đã quá hạn.");
    return item;
  }

  @Override
  public Map<String, Object> saveAssignment(String owner, String assignmentId, Assignment v) {
    var c = ownedClass(v.classId(), owner);
    Set<String> lessons = catalog.lessons((String) c.get("topicId"));
    if (new HashSet<>(v.lessonIds()).size() != v.lessonIds().size() || !lessons.containsAll(v.lessonIds()))
      throw ApiException.bad("Bài học phải thuộc chủ đề của lớp và không trùng nhau.");
    var configs = v.lessonConfigs() == null ? Map.<String, LessonConfig>of() : v.lessonConfigs();
    if (!v.lessonIds().containsAll(configs.keySet())
        || !Set.of("bubble", "selection", "insertion", "merge", "quick").containsAll(configs.keySet()))
      throw ApiException.bad("Chỉ được cấu hình các bài Sorting đã chọn.");
    if (v.status().equals("Active") && v.due() == null)
      throw ApiException.bad("Hãy đặt hạn hoàn thành trước khi giao bài.");
    if (v.status().equals("Closed"))
      throw ApiException.bad("Chỉ có thể lưu bản nháp hoặc giao bài.");
    if (assignmentId != null) {
      var previous = db.findSaveAssignment((r, n) -> assignment(r), assignmentId, v.classId())
          .stream().findFirst().orElseThrow(ApiException::missing);
      if (!previous.get("status").equals("Draft"))
        throw ApiException.bad("Chỉ có thể sửa bản nháp.");
      var entity = assignments.findById(assignmentId).orElseThrow(ApiException::missing);
      entity.update(v.title().trim(), v.description(), v.status(), v.due(), encode(v.lessonIds()), encode(configs));
      assignments.saveAndFlush(entity);
    } else {
      assignmentId = id();
      assignments.saveAndFlush(new AssignmentEntity(assignmentId, v.classId(), v.title().trim(), v.description(),
          v.status(), v.due(), encode(v.lessonIds()), encode(configs)));
    }
    audit(owner, "assignment.save");
    return db.findSaveAssignment2((r, n) -> assignment(r), assignmentId).getFirst();
  }

  @Override
  public void validateQuiz(Quiz v) {
    if (v.status().equals("Published") && v.questions().isEmpty())
      throw ApiException.bad("Thêm ít nhất một câu hỏi.");
    Set<String> ids = new HashSet<>();
    for (Question q : v.questions()) {
      if (!ids.add(q.id())) throw ApiException.bad("Mã câu hỏi bị trùng.");
      Set<String> options = new HashSet<>(), labels = new HashSet<>();
      for (Option option : q.options()) {
        if (!options.add(option.id())) throw ApiException.bad("Mã lựa chọn bị trùng.");
        if (v.status().equals("Published")
            && (option.text().isBlank() || !labels.add(option.text().trim().toLowerCase(Locale.ROOT))))
          throw ApiException.bad("Lựa chọn không được trống hoặc trùng nhau.");
      }
      if (!q.correctOptionId().isEmpty() && !options.contains(q.correctOptionId()))
        throw ApiException.bad("Đáp án không còn trong các lựa chọn.");
      if (v.status().equals("Published") && (q.prompt().isBlank() || q.correctOptionId().isBlank()))
        throw ApiException.bad("Câu hỏi cần có nội dung và đáp án đúng.");
    }
    if (new HashSet<>(v.materialIds()).size() != v.materialIds().size())
      throw ApiException.bad("Tài liệu bị trùng.");
    for (String mid : v.materialIds())
      if (db.findValidateQuiz(Integer.class, mid, v.classId()) != 1)
        throw ApiException.bad("Tài liệu không thuộc lớp này.");
  }

  @Override
  public Map<String, Object> saveQuiz(String owner, String quizId, Quiz v) {
    ownedClass(v.classId(), owner);
    validateQuiz(v);
    if (quizId != null) {
      var previous = db.findSaveQuiz((r, n) -> quiz(r), quizId, v.classId())
          .stream().findFirst().orElseThrow(ApiException::missing);
      if (!previous.get("status").equals("Draft"))
        throw ApiException.bad("Nội dung đã công bố được giữ nguyên.");
      var entity = quizzes.findById(quizId).orElseThrow(ApiException::missing);
      entity.update(v.title().trim(), v.description(), v.status(), v.due(), encode(v.questions()));
      quizzes.saveAndFlush(entity);
      quizMaterials.deleteByQuizId(quizId);
    } else {
      quizId = id();
      quizzes.saveAndFlush(new QuizEntity(quizId, v.classId(), v.title().trim(), v.description(),
          v.status(), v.due(), encode(v.questions())));
    }
    for (String mid : v.materialIds())
      quizMaterials.save(new QuizMaterialEntity(quizId, mid));
    quizMaterials.flush();
    audit(owner, "quiz.save");
    return db.findSaveQuiz2((r, n) -> quiz(r), quizId).getFirst();
  }

  @Override
  public void removeQuiz(String owner, String quizId) {
    String cid = db.findRemoveQuiz((r, n) -> r.getString(1), quizId)
        .stream().findFirst().orElseThrow(ApiException::missing);
    ownedClass(cid, owner);
    if (db.updateRemoveQuiz(quizId) != 1)
      throw ApiException.bad("Chỉ có thể xóa bản nháp.");
    audit(owner, "quiz.delete");
  }
}
