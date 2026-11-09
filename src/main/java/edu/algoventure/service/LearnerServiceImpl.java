package edu.algoventure.service;
import edu.algoventure.repository.JdbcValues;

import edu.algoventure.exception.ApiException;
import edu.algoventure.repository.LearnerRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.persistence.entity.EnrollmentEntity;
import edu.algoventure.persistence.repository.ClassroomJpaRepository;
import edu.algoventure.persistence.repository.EnrollmentJpaRepository;
import edu.algoventure.service.PortalService;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearnerDtos.*;

@org.springframework.stereotype.Service
@Transactional
public class LearnerServiceImpl implements LearnerService {
  private final LearnerRepository repository;
  private final PortalService s;

  private final UserRepository users;
  private final ClassroomJpaRepository classrooms;
  private final EnrollmentJpaRepository enrollments;

  public LearnerServiceImpl(PortalService s, UserRepository users, LearnerRepository repository, ClassroomJpaRepository classrooms, EnrollmentJpaRepository enrollments) { this.repository = repository;  this.s=s; this.users=users; this.classrooms=classrooms; this.enrollments=enrollments; }

  public String user(Authentication a) {
    String id=users.byEmail(a.getName()).id();
    repository.findUser(id);
    return id;
  }

  public void enrolled(String uid,String cid) {
    if(repository.findEnrolled(Integer.class,uid,cid)!=1) throw ApiException.missing();
  }

  public Object classroom(String uid,String cid) {
    enrolled(uid,cid);
    return repository.findClassroom(
      (r,n)->s.map("id",cid,"title",r.getString("name"),"instructorName",r.getString("teacher"),"joinedAt",JdbcValues.timestamp(r,"created_at")),cid);
  }

   @Transactional(readOnly = true)
  public Object classes(Authentication a) {
    String uid=user(a);
    return repository.findClasses((r,n)->r.getString(1),uid).stream().map(cid->classroom(uid,cid)).toList();
  }

    public Object join(Authentication a,  Join v) {
    String uid=user(a);
    String cid=classrooms.findByInviteCode(v.code().toUpperCase(Locale.ROOT)).map(c -> c.getId()).orElseThrow(()->ApiException.bad("Mã mời không tồn tại."));
    if(enrollments.existsByUserIdAndClassId(uid,cid)) throw ApiException.bad("Bạn đã tham gia lớp này.");
    enrollments.saveAndFlush(new EnrollmentEntity(s.id(),cid,uid));
    return classroom(uid,cid);
  }

    public void leave(Authentication a, String cid) {
    String uid=user(a);enrolled(uid,cid);
    enrollments.delete(enrollments.findByUserIdAndClassId(uid,cid).orElseThrow(ApiException::missing));
    enrollments.flush();
  }

  public String deadline(Object date) {
    String text=Objects.toString(date,"");
    return text.isEmpty()?"":LocalDate.parse(text).plusDays(1).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant().toString();
  }

  public void beforeDue(Map<String,Object> item) {
    String due=deadline(item.get("due"));
    if(!due.isEmpty()&&!Instant.now().isBefore(Instant.parse(due))) throw ApiException.bad("Bài đã quá hạn. Không thể nộp thêm lượt làm bài.");
  }

  @SuppressWarnings("unchecked")
  public Map<String,Object> publicItem(Map<String,Object> item,boolean quiz, boolean reveal) {
    var out=s.map("id",item.get("id"),"classroomId",item.get("classId"),"title",item.get("title"),"description",item.get("description"),"dueAt",deadline(item.get("due")),"kind",quiz?"quiz":"challenge","lessonIds",quiz?List.of():item.get("lessonIds"));
    if(!quiz) out.put("lessonConfigs",item.get("lessonConfigs"));
    List<Object> questions=new ArrayList<>();
    if(quiz) for(var q:(List<Map<String,Object>>)item.get("questions")) {
      var options=(List<Map<String,Object>>)q.get("options");
      int correct=-1;for(int i=0;i<options.size();i++)if(options.get(i).get("id").equals(q.get("correctOptionId")))correct=i;
      var pq=s.map("id",q.get("id"),"prompt",q.get("prompt"),"options",options.stream().map(o->o.get("text")).toList(),"points",q.get("points"));
      if(reveal){pq.put("correctIndex",correct);pq.put("explanation",q.get("explanation"));}
      questions.add(pq);
    }
    out.put("questions",questions);return out;
  }

  public Map<String,Object> item(String uid,String id) {
    var rows=repository.findItem((r,n)->s.quiz(r),id);
    boolean quiz=!rows.isEmpty();
    if(!quiz)rows=repository.findItem2((r,n)->s.assignment(r),id);
    var item=rows.stream().findFirst().orElseThrow(ApiException::missing);
    enrolled(uid,(String)item.get("classId"));
    item.put("isQuiz",quiz);return item;
  }

   @Transactional(readOnly = true)
  public Object assignments(Authentication a, String cid) {
    String uid=user(a);enrolled(uid,cid);
    var result=new ArrayList<Object>();
    repository.findAssignments((r,n)->s.quiz(r),cid).forEach(q->result.add(publicItem(q,true,false)));
    repository.findAssignments2((r,n)->s.assignment(r),cid).forEach(q->{
      var out=publicItem(q,false,false);
      out.put("completedLessonIds",repository.findAssignments3((r,n)->r.getString(1),q.get("id"),uid).stream().filter(s.catalog()::isCurrent).toList());
      result.add(out);
    });
    return result;
  }

   @Transactional(readOnly = true)
  public Object assignment(Authentication a, String id) {
    String uid=user(a);var q=item(uid,id);
    boolean reveal=repository.findAssignment(Integer.class,uid,id)>0;
    var out=publicItem(q,(boolean)q.get("isQuiz"),reveal);
    if(!(boolean)q.get("isQuiz")) out.put("completedLessonIds",repository.findAssignment2((r,n)->r.getString(1),id,uid).stream().filter(s.catalog()::isCurrent).toList());
    return out;
  }

  
  
  
  public Object submit(Authentication a, String id,  Submit v) {
    String uid=user(a);var q=item(uid,id);
    if(!(boolean)q.get("isQuiz"))throw ApiException.bad("Hãy hoàn thành các màn chơi được giao.");
    var old=repository.findSubmit((r,n)->s.map("quizId",r.getString(1),"result",s.decode(r.getString(2))),uid,v.clientAttemptId().toString());
    if(!old.isEmpty()) {
      if(!id.equals(old.getFirst().get("quizId")))throw ApiException.bad("Mã lượt nộp đã được sử dụng.");
      return old.getFirst().get("result");
    }
    beforeDue(q);
    var questions=(List<Map<String,Object>>)q.get("questions");
    Map<String,Integer> input=new HashMap<>();
    Set<String> ids=new HashSet<>();questions.forEach(question->ids.add((String)question.get("id")));
    Set<String> seen=new HashSet<>();
    for(var answer:v.answers()) {
      if(!ids.contains(answer.questionId())||!seen.add(answer.questionId()))throw ApiException.bad("Câu trả lời bị trùng hoặc không thuộc bài.");
      input.put(answer.questionId(),answer.selectedIndex());
    }
    int correct=0,earned=0,totalPoints=0;var answers=new ArrayList<>();
    for(var question:questions) {
      var options=(List<Map<String,Object>>)question.get("options");
      Integer index=input.get(question.get("id"));
      if(index!=null&&index>=options.size())throw ApiException.bad("Lựa chọn không hợp lệ.");
      int points=((Number)question.get("points")).intValue();totalPoints+=points;
      if(index!=null&&options.get(index).get("id").equals(question.get("correctOptionId"))){correct++;earned+=points;}
      answers.add(s.map("questionId",question.get("id"),"selectedIndex",index));
    }
    int score=(int)Math.round(earned*100.0/totalPoints);String attempt=s.id();
    var result=s.map("id",attempt,"assignmentId",id,"submittedAt",Instant.now().toString(),"answers",answers,"correctCount",correct,"total",questions.size(),"scorePercent",score);
    repository.updateSubmit(attempt,uid,id,v.clientAttemptId().toString(),s.encode(result),score);
    return result;
  }

   @Transactional(readOnly = true)
  public Object attempts(Authentication a, String id) {
    String uid=user(a);var q=item(uid,id);
    if(!(boolean)q.get("isQuiz"))return List.of();
    return repository.findAttempts((r,n)->s.decode(r.getString(1)),uid,id);
  }
}
