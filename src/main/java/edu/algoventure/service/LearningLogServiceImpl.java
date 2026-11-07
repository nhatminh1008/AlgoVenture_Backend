package edu.algoventure.service;
import edu.algoventure.dto.GameplayLogDtos;
import edu.algoventure.repository.JdbcValues;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.BubbleTrace;
import edu.algoventure.model.Catalog;
import edu.algoventure.model.PracticeCatalog;
import edu.algoventure.repository.LearningLogRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.service.PortalService;
import jakarta.validation.constraints.*;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearningLogDtos.*;

@org.springframework.stereotype.Service
@Transactional
public class LearningLogServiceImpl implements LearningLogService {
  private final LearningLogRepository repository;
  public static final String KC=BubbleTrace.KNOWLEDGE_COMPONENT;

  private final PortalService s;

  private final UserRepository users;

  private final PracticeCatalog catalog;
  private final Catalog lessons;

  public LearningLogServiceImpl(PortalService s, UserRepository users, PracticeCatalog catalog, Catalog lessons, LearningLogRepository repository) {
    this.repository = repository; this.s=s; this.users=users; this.catalog=catalog; this.lessons=lessons;
  }

  public String owner(Authentication auth) { return users.byEmail(auth.getName()).id(); }

  
  public Object upload(Authentication auth, UUID id,  Upload v) {
    String uid=owner(auth), aid=id.toString();
    // Serialize creation/append for this account, including simultaneous retry requests.
    repository.findUpload(uid);
    var issued=repository.findUpload2(aid);
    if(!issued.isEmpty()) {
      var challenge=issued.getFirst();
      if(!uid.equals(challenge.get("user_id"))) throw ApiException.missing();
      if(!challenge.get("difficulty").equals(v.difficulty()) || v.activity()!=null
          || !Objects.equals(challenge.get("assignment_id"),Objects.toString(v.assignmentId(),null))
          || !v.input().equals(s.decode((String)challenge.get("input_json"))))
        throw ApiException.bad("Nhật ký Bubble Sort không khớp đề máy chủ đã cấp.");
    }
    if(v.source().equals("classroom")!=(v.assignmentId()!=null)) throw ApiException.bad("Nguồn bài chơi không khớp bài giao.");
    if((v.activity()!=null)!=(v.exerciseId()!=null) || (v.recommendationId()!=null && v.exerciseId()==null)) throw ApiException.bad("Thông tin bài luyện bổ trợ chưa đầy đủ.");
    int timeLimitMs=300000;
    if(v.assignmentId()!=null && v.activity()==null) {
      var item=s.learnerAssignment(uid,v.assignmentId().toString(),"bubble");
      var config=(Map<?,?>)((Map<?,?>)item.get("lessonConfigs")).get("bubble");
      if(config!=null && config.get("timeLimitSeconds") instanceof Number seconds) timeLimitMs=seconds.intValue()*1000;
    }
    String metadata=s.encode(new Header(v));
    var attempts=repository.findUpload3(uid,aid);
    if(!attempts.isEmpty()&&!attempts.getFirst().get("metadata").equals(metadata)) throw LearningLogService.conflict("Mã lượt chơi đã dùng với cấu hình khác.");
    if(attempts.isEmpty() && v.exerciseId()!=null) {
      var exercise=catalog.get(v.exerciseId());
      if(!exercise.input().equals(v.input()) || !exercise.difficulty().equals(v.difficulty())) throw ApiException.bad("Cấu hình không khớp bài luyện.");
      if(v.recommendationId()!=null) {
        var records=repository.findUpload4(v.recommendationId().toString(),uid);
        if(records.isEmpty()) throw ApiException.missing();
        var response=(Map<?,?>)s.decode((String)records.getFirst().get("response_json"));
        var context=(Map<?,?>)s.decode((String)records.getFirst().get("context_json"));
        if(!"ready".equals(response.get("status")) || !v.exerciseId().equals(response.get("exerciseId"))
            || !Objects.equals(Objects.toString(v.assignmentId(),null),context.get("assignmentId"))) throw ApiException.bad("Bài luyện không khớp đề xuất.");
      }
    }
    if(attempts.isEmpty()&&v.assignmentId()!=null) {
      var assignment=repository.findUpload5(v.assignmentId().toString(),uid);
      if(assignment.isEmpty()||!((List<?>)s.decode((String)assignment.getFirst().get("lesson_ids"))).contains("bubble")) throw ApiException.missing();
    }
    var old=repository.findUpload6((r,n)->r.getString(1),uid,aid);
    for(int i=0;i<Math.min(old.size(),v.events().size());i++) if(!old.get(i).equals(s.encode(v.events().get(i)))) throw LearningLogService.conflict("Không được thay đổi sự kiện đã ghi nhận.");
    var trace=new BubbleTrace(v.input());
    var evaluations=new ArrayList<Map<String,Object>>();
    Set<UUID> seen=new HashSet<>();
    String status="in_progress";
    int lastElapsed=0,opportunity=1;
    boolean first=true,paused=false;
    for(int i=0;i<v.events().size();i++) {
      var e=v.events().get(i);
      if(e.sequence()!=i+1||!seen.add(e.eventId())||e.elapsedMs()<lastElapsed||e.elapsedMs()>timeLimitMs||!status.equals("in_progress")) throw ApiException.bad("Chuỗi sự kiện không liên tục, bị trùng hoặc đã kết thúc.");
      lastElapsed=e.elapsedMs();
      var before=trace.snapshot();
      Map<String,Object> evaluation=s.map("sequence",e.sequence(),"eventId",e.eventId(),"kind",e.kind());
      if(e.kind().equals("move")) {
        if(paused||e.itemId()==null||e.targetIndex()==null||e.inputMethod()==null||e.reason()!=null||!before.equals(e.before())) throw ApiException.bad("Trạng thái trước thao tác không khớp engine Bubble Sort.");
        int comparisons=trace.comparisons;
        boolean correct=trace.move(e.itemId(),e.targetIndex());
        evaluation.putAll(s.map("kcId",KC,"correct",correct,"opportunity",opportunity,"firstResponse",first,
            "before",before,"after",trace.snapshot(),"automaticComparisons",trace.comparisons-comparisons-(correct?1:0)));
        first=false;
        if(correct) { opportunity++; first=true; }
      } else {
        if(e.itemId()!=null||e.targetIndex()!=null||e.inputMethod()!=null||e.before()!=null) throw ApiException.bad("Sự kiện vòng đời không được mang thao tác đổi chỗ.");
        switch(e.kind()) {
          case "pause" -> { if(paused||!Set.of("settings","hidden").contains(Objects.toString(e.reason(),""))) throw ApiException.bad("Tạm dừng không hợp lệ."); paused=true; }
          case "resume" -> { if(!paused||e.reason()!=null) throw ApiException.bad("Tiếp tục không hợp lệ."); paused=false; }
          case "completed" -> { if(!trace.done||e.elapsedMs()>=timeLimitMs||e.reason()!=null) throw ApiException.bad("Chưa hoàn thành Bubble Sort."); status="completed"; }
          case "timed_out" -> { if(trace.done||e.elapsedMs()!=timeLimitMs||!"timeout".equals(e.reason())) throw ApiException.bad("Hết giờ không hợp lệ."); status="timed_out"; }
          case "abandoned" -> { if(!Set.of("leave","restart","harder").contains(Objects.toString(e.reason(),""))) throw ApiException.bad("Lý do kết thúc không hợp lệ."); status="abandoned"; }
          default -> throw ApiException.bad("Sự kiện không hỗ trợ.");
        }
      }
      evaluations.add(evaluation);
    }
    if(attempts.isEmpty()) repository.updateUpload(uid,aid,"bubble",metadata,Timestamp.from(v.startedAt()));
    for(int i=old.size();i<v.events().size();i++) {
      var e=v.events().get(i);
      repository.updateUpload2(uid,aid,e.sequence(),e.eventId().toString(),e.kind(),Timestamp.from(e.occurredAt()),s.encode(e),s.encode(evaluations.get(i)));
    }
    if(v.events().size()>=old.size()) repository.updateUpload3(status,v.events().size(),uid,aid);
    var saved=repository.findUpload7(uid,aid);
    return s.map("clientAttemptId",id,"acknowledgedSequence",saved.get("event_count"),"status",saved.get("status"));
  }

  public Object uploadGameplay(Authentication auth, UUID id, GameplayLogDtos.Upload upload) {
    if ("bubble".equals(upload.lessonId()) || !lessons.isCurrent(upload.lessonId())) throw ApiException.missing();
    if (upload.source().equals("classroom") != (upload.assignmentId() != null))
      throw ApiException.bad("Nguồn bài chơi không khớp bài giao.");

    String uid = owner(auth), aid = id.toString();
    repository.findUpload(uid);
    if (!repository.findUpload2(aid).isEmpty()) throw LearningLogService.conflict("Mã lượt chơi đã dùng cho Bubble Sort.");
    var attempts = repository.findUpload3(uid, aid);
    String metadata = s.encode(s.map("schemaVersion", upload.schemaVersion(), "engineVersion", upload.engineVersion(),
        "lessonId", upload.lessonId(), "mode", upload.mode(), "source", upload.source(), "assignmentId", upload.assignmentId(),
        "difficulty", upload.difficulty(), "stage", upload.stage(), "startedAt", upload.startedAt()));
    if (!attempts.isEmpty() && !attempts.getFirst().get("metadata").equals(metadata))
      throw LearningLogService.conflict("Mã lượt chơi đã dùng với cấu hình khác.");
    if (attempts.isEmpty() && upload.assignmentId() != null) {
      var assignment = repository.findUpload5(upload.assignmentId().toString(), uid);
      if (assignment.isEmpty() || ((List<?>) s.decode((String) assignment.getFirst().get("lesson_ids"))).stream()
          .map(Object::toString).flatMap(lesson -> Catalog.currentLessons(lesson).stream()).noneMatch(upload.lessonId()::equals))
        throw ApiException.missing();
    }

    var old = repository.findUpload6((r, n) -> r.getString(1), uid, aid);
    var encoded = new ArrayList<String>();
    var ids = new HashSet<UUID>();
    String status = "in_progress";
    int elapsed = 0;
    boolean paused = false;
    for (var event : upload.events()) {
      int index = encoded.size();
      if (event.sequence() != index + 1 || !ids.add(event.eventId()) || event.elapsedMs() < elapsed || !status.equals("in_progress"))
        throw ApiException.bad("Chuỗi sự kiện không liên tục, bị trùng hoặc đã kết thúc.");
      elapsed = event.elapsedMs();
      if ("action".equals(event.kind()) != (event.action() != null)
          || (event.details() != null && (event.action() == null || event.details().values().stream()
              .anyMatch(value -> !value.isValueNode() || (value.isTextual() && value.textValue().length() > 240)))))
        throw ApiException.bad("Dữ liệu thao tác không hợp lệ.");
      switch (event.kind()) {
        case "pause", "resume" -> {
          boolean nextPaused = event.kind().equals("pause");
          if (nextPaused == paused) throw ApiException.bad("Trạng thái tạm dừng không hợp lệ.");
          paused = nextPaused;
        }
        case "completed", "abandoned", "timed_out" -> status = event.kind();
        default -> {}
      }
      String raw = s.encode(event);
      if (index < old.size() && !old.get(index).equals(raw)) throw LearningLogService.conflict("Không được thay đổi sự kiện đã ghi nhận.");
      encoded.add(raw);
    }
    if (attempts.isEmpty()) repository.updateUpload(uid, aid, upload.lessonId(), metadata, Timestamp.from(upload.startedAt()));
    for (int i = old.size(); i < encoded.size(); i++) {
      var event = upload.events().get(i);
      repository.updateUpload2(uid, aid, event.sequence(), event.eventId().toString(), event.kind(),
          Timestamp.from(event.occurredAt()), encoded.get(i), "{}");
    }
    if (encoded.size() >= old.size()) repository.updateUpload3(status, encoded.size(), uid, aid);
    var saved = repository.findUpload7(uid, aid);
    return s.map("clientAttemptId", id, "acknowledgedSequence", saved.get("event_count"), "status", saved.get("status"));
  }

  @Transactional(readOnly = true)
  public Map<String,Object> read(String uid,UUID id) {
    var rows=repository.findRead((r,n)->s.map("metadata",r.getString("metadata"),"status",r.getString("status"),"event_count",r.getInt("event_count"),"receivedAt",JdbcValues.timestamp(r,"received_at"),"updatedAt",JdbcValues.timestamp(r,"updated_at")),uid,id.toString());
    if(rows.isEmpty()) throw ApiException.missing();
    var row=rows.getFirst();
    return s.map("clientAttemptId",id,"metadata",s.decode((String)row.get("metadata")),"status",row.get("status"),"eventCount",row.get("event_count"),"receivedAt",row.get("receivedAt"),"updatedAt",row.get("updatedAt"),
        "events",repository.findRead2((r,n)->s.map("event",s.decode(r.getString(1)),"evaluation",s.decode(r.getString(2)),"receivedAt",JdbcValues.timestamp(r,"received_at")),uid,id.toString()));
  }

   @Transactional(readOnly = true)
  public Object get(Authentication auth, UUID id) { return read(owner(auth),id); }

  
  @Transactional(readOnly = true)
  public Object observations(Authentication auth, UUID id) {
    var attempt=read(owner(auth),id);
    if ("gameplay-v1".equals(((Map<?, ?>) attempt.get("metadata")).get("engineVersion")))
      return s.map("schemaVersion", 1, "clientAttemptId", id, "metadata", attempt.get("metadata"),
          "modelStatus", "not_available", "mastery", null, "observations", List.of());
    var events=(List<Map<String,Object>>)attempt.get("events");
    List<Object> observations=new ArrayList<>();
    int decisions=0,correct=0;
    for(var row:events) {
      var event=(Map<String,Object>)row.get("event"); var evaluation=(Map<String,Object>)row.get("evaluation");
      if(!"move".equals(event.get("kind"))) continue;
      decisions++; if(Boolean.TRUE.equals(evaluation.get("correct"))) correct++;
      if(Boolean.TRUE.equals(evaluation.get("firstResponse"))) observations.add(s.map("eventId",event.get("eventId"),"sequence",event.get("sequence"),"occurredAt",event.get("occurredAt"),"receivedAt",row.get("receivedAt"),"elapsedMs",event.get("elapsedMs"),"kcId",KC,"response",Boolean.TRUE.equals(evaluation.get("correct"))?1:0,"opportunity",evaluation.get("opportunity")));
    }
    return s.map("schemaVersion",1,"clientAttemptId",id,"metadata",attempt.get("metadata"),"modelStatus","checkpoint_not_configured","mastery",null,
        "knowledgeComponent",s.map("id",KC,"description","Thực hiện phép đổi chỗ kế tiếp hợp lệ trong Bubble Sort"),
        "support",s.map("automaticKeeps",true,"immediateFeedback",true,"fixedTailVisible",true,"hintsAvailable",false),
        "decisions",decisions,"correctDecisions",correct,"retryDecisions",decisions-observations.size(),"observations",observations,
        "limitations",List.of("Only first responses per swap opportunity are model observations; retries stay in raw logs.","Automatic keeps, pass changes and completion are not learner answers.","This task does not measure an explicit keep/no-swap decision or unassisted mastery.","Semantic KC IDs require a verified mapping/training pipeline before simpleKT inference."));
  }
}
