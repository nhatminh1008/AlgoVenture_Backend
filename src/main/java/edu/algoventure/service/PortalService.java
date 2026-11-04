package edu.algoventure.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Catalog;
import edu.algoventure.repository.PortalRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import edu.algoventure.repository.JdbcValues;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static edu.algoventure.dto.PortalDtos.*;

@Service
@Transactional
public class PortalService {
  private final PortalRepository db;

  private final ObjectMapper json;

  private final Catalog catalog;

  public PortalService(PortalRepository db, ObjectMapper json, Catalog catalog) {
    this.db = db;
    this.json = json;
    this.catalog = catalog;
  }



  public Catalog catalog() {
    return catalog;
  }

  public String id() {
    return UUID.randomUUID().toString();
  }

  public String encode(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  public Object decode(String value) {
    try {
      return json.readValue(value, Object.class);
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  public Map<String, Object> map(Object... pairs) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
    return result;
  }

  public void audit(String actor, String action) {
    db.updateAudit( id(), actor, action);
  }

  public Map<String, Object> classroom(ResultSet r) throws SQLException {
    return map(
        "id",
        r.getString("id"),
        "inviteCode", r.getString("invite_code"),
        "instructorId",
        r.getString("instructor_id"),
        "name",
        r.getString("name"),
        "description",
        r.getString("description"),
        "topicId",
        r.getString("topic_id"),
        "level",
        r.getString("level"),
        "createdAt",
        JdbcValues.timestamp(r, "created_at"));
  }

  public Map<String, Object> ownedClass(String classId, String owner) {
    // Serialize writes within a class, including quiz publication and material deletion.
    return db.findOwnedClass(
            (r, n) -> classroom(r),
            classId,
            owner)
        .stream()
        .findFirst()
        .orElseThrow(ApiException::missing);
  }

  public Map<String, Object> assignment(ResultSet r) throws SQLException {
    return map(
        "id",
        r.getString("id"),
        "classId",
        r.getString("class_id"),
        "title",
        r.getString("title"),
        "description",
        r.getString("description"),
        "status",
        r.getString("status"),
        "due",
        Objects.toString(r.getDate("due"), ""),
        "lessonIds",
        decode(r.getString("lesson_ids")), "lessonConfigs", decode(r.getString("lesson_configs")));
  }

  public Map<String, Object> quiz(ResultSet r) throws SQLException {
    String quizId = r.getString("id");
    return map(
        "id",
        quizId,
        "classId",
        r.getString("class_id"),
        "title",
        r.getString("title"),
        "description",
        r.getString("description"),
        "status",
        r.getString("status"),
        "due",
        Objects.toString(r.getDate("due"), ""),
        "questions",
        decode(r.getString("questions")),
        "createdAt",
        JdbcValues.timestamp(r, "created_at"),
        "updatedAt",
        JdbcValues.timestamp(r, "updated_at"),
        "materialIds",
        db.findQuiz(
            (x, n) -> x.getString(1),
            quizId));
  }

  public Map<String, Object> state(String owner) {
    return map(
        "classes",
        db.findState(
            (r, n) -> classroom(r),
            owner),
        "assignments",
        db.findState2(
            (r, n) -> assignment(r),
            owner),
        "quizzes",
        db.findState3(
            (r, n) -> quiz(r),
            owner),
        "students",
        db.findState4(
            (r, n) -> student(r.getString("id"),r.getString("user_id"),r.getString("class_id"),r.getString("name"),r.getString("email")),
            owner));
  }

  public Map<String,Object> student(String enrollmentId,String uid,String cid,String name,String email) {
    var scores=db.findStudent((r,n)->r.getInt("best"),cid,uid);
    Double score=scores.isEmpty()?null:scores.stream().mapToInt(Integer::intValue).average().orElse(0);
    int required=0,finished=0;
    for(var assignment:db.findStudent2((r,n)->assignment(r),cid)) {
      required+=((java.util.List<?>)assignment.get("lessonIds")).size();
      var assigned=(java.util.List<?>)assignment.get("lessonIds");
      finished+=db.findStudent3((r,n)->r.getString(1),assignment.get("id"),uid).stream().filter(assigned::contains).count();
    }
    return map("id",enrollmentId,"classId",cid,"name",name,"email",email,"score",score==null?null:Math.round(score),"quizzesSubmitted",scores.size(),"completedLessons",finished,"assignedLessons",required,"progressPercent",required==0?null:Math.round(finished*100.0/required));
  }

  public Map<String, Object> saveClass(String owner, String classId, Classroom v) {
    catalog.lessons(v.topicId());
    if (classId != null) {
      var existing = ownedClass(classId, owner);
      if (!existing.get("topicId").equals(v.topicId())
          && db.findSaveClass(
                  Integer.class,
                  classId,
                  classId)
              > 0) throw ApiException.bad("Lớp đã có bộ bài nên không thể đổi chủ đề.");
      db.updateSaveClass(
          v.name().trim(),
          v.name().trim().toLowerCase(Locale.ROOT),
          v.description().trim(),
          v.topicId(),
          v.level(),
          classId);
    } else {
      classId = id();
      db.updateSaveClass2(
          classId,
          owner,
          v.name().trim(),
          v.name().trim().toLowerCase(Locale.ROOT),
          v.description().trim(),
          v.topicId(),
          v.level(),
          classId.replace("-", "").substring(0,8).toUpperCase(Locale.ROOT));
    }
    audit(owner, "classroom.save");
    return ownedClass(classId, owner);
  }

  public Map<String,Object> learnerAssignment(String uid, String id, String lesson) {
    var rows = db.findLearnerAssignment( (r,n)->assignment(r), id,uid);
    if(rows.isEmpty()) throw ApiException.missing();
    var item=rows.getFirst();
    if(!((List<?>)item.get("lessonIds")).contains(lesson)) throw ApiException.missing();
    String due=Objects.toString(item.get("due"),"");
    if(!due.isEmpty() && java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).isAfter(java.time.LocalDate.parse(due)))
      throw ApiException.bad("Bài giao đã quá hạn.");
    return item;
  }

  public Map<String, Object> saveAssignment(String owner, String assignmentId, Assignment v) {
    var c = ownedClass(v.classId(), owner);
    Set<String> lessons = catalog.lessons((String) c.get("topicId"));
    if (new HashSet<>(v.lessonIds()).size() != v.lessonIds().size()
        || !lessons.containsAll(v.lessonIds()))
      throw ApiException.bad("Bài học phải thuộc chủ đề của lớp và không trùng nhau.");
    var configs = v.lessonConfigs() == null ? Map.<String, LessonConfig>of() : v.lessonConfigs();
    if (!v.lessonIds().containsAll(configs.keySet()) || !Set.of("bubble","selection","insertion","merge","quick").containsAll(configs.keySet()))
      throw ApiException.bad("Chỉ được cấu hình các bài Sorting đã chọn.");
    if (v.status().equals("Active") && v.due() == null)
      throw ApiException.bad("Hãy đặt hạn hoàn thành trước khi giao bài.");
    if (v.status().equals("Closed"))
      throw ApiException.bad("Chỉ có thể lưu bản nháp hoặc giao bài.");
    if (assignmentId != null) {
      var previous =
          db.findSaveAssignment(
                  (r, n) -> assignment(r),
                  assignmentId,
                  v.classId())
              .stream()
              .findFirst()
              .orElseThrow(ApiException::missing);
      if (!previous.get("status").equals("Draft"))
        throw ApiException.bad("Chỉ có thể sửa bản nháp.");
      db.updateSaveAssignment(
          v.title().trim(),
          v.description(),
          v.status(),
          v.due(),
          encode(v.lessonIds()),
          encode(configs),
          assignmentId);
    } else {
      assignmentId = id();
      db.updateSaveAssignment2(
          assignmentId,
          v.classId(),
          v.title().trim(),
          v.description(),
          v.status(),
          v.due(),
          encode(v.lessonIds()), encode(configs));
    }
    audit(owner, "assignment.save");
    return db.findSaveAssignment2( (r, n) -> assignment(r), assignmentId)
        .getFirst();
  }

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
            && (option.text().isBlank()
                || !labels.add(option.text().trim().toLowerCase(Locale.ROOT))))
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
      if (db.findValidateQuiz(
              Integer.class,
              mid,
              v.classId())
          != 1) throw ApiException.bad("Tài liệu không thuộc lớp này.");
  }

  public Map<String, Object> saveQuiz(String owner, String quizId, Quiz v) {
    ownedClass(v.classId(), owner);
    validateQuiz(v);
    if (quizId != null) {
      var previous =
          db.findSaveQuiz(
                  (r, n) -> quiz(r),
                  quizId,
                  v.classId())
              .stream()
              .findFirst()
              .orElseThrow(ApiException::missing);
      if (!previous.get("status").equals("Draft"))
        throw ApiException.bad("Nội dung đã công bố được giữ nguyên.");
      db.updateSaveQuiz(
          v.title().trim(),
          v.description(),
          v.status(),
          v.due(),
          encode(v.questions()),
          quizId);
      db.updateSaveQuiz2( quizId);
    } else {
      quizId = id();
      db.updateSaveQuiz3(
          quizId,
          v.classId(),
          v.title().trim(),
          v.description(),
          v.status(),
          v.due(),
          encode(v.questions()));
    }
    for (String mid : v.materialIds())
      db.updateSaveQuiz4( quizId, mid);
    audit(owner, "quiz.save");
    return db.findSaveQuiz2( (r, n) -> quiz(r), quizId).getFirst();
  }

  public void removeQuiz(String owner, String quizId) {
    String cid =
        db.findRemoveQuiz( (r, n) -> r.getString(1), quizId)
            .stream()
            .findFirst()
            .orElseThrow(ApiException::missing);
    ownedClass(cid, owner);
    if (db.updateRemoveQuiz( quizId) != 1)
      throw ApiException.bad("Chỉ có thể xóa bản nháp.");
    audit(owner, "quiz.delete");
  }
}
