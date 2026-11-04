package edu.algoventure.service;
import edu.algoventure.repository.JdbcValues;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Catalog;
import edu.algoventure.repository.GameRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.security.LearnerSessions;
import edu.algoventure.service.PortalService;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameDtos.*;

@org.springframework.stereotype.Service
@Transactional
public class GameService {
  private final GameRepository repository;
  private static final Random challengeRandom = new java.security.SecureRandom();

  private final PortalService s;

  private final UserRepository users;

  private final LearnerSessions sessions;

  public GameService(PortalService s, UserRepository users, LearnerSessions sessions, GameRepository repository) { this.repository = repository;  this.s=s; this.users=users; this.sessions=sessions; }

  public String user(Authentication auth) {
    var account=users.byEmail(auth.getName()); sessions.profile(account); return account.id();
  }

   public Object state(Authentication auth) {
    var result=state(user(auth));
    result.put("lessonRules", repository.findState( (r,n) -> {
      var config=(Map<?,?>)s.decode(r.getString("config"));
      return s.map("id",r.getString("id"),"published","Published".equals(r.getString("status")),"prerequisites",config.get("prerequisites"));
    }));
    result.put("leaderboardEnabled", leaderboardEnabled());
    return result;
  }

  public Map<String,Object> state(String uid) {
    var profile=repository.findState2((r,n)->s.map("name",r.getString("display_name"),"avatar",r.getString("avatar"),"avatarImage",r.getString("avatar_image"),"joinedAt",JdbcValues.timestamp(r,"joined")),uid);
    var history=repository.findState3((r,n)->s.map("lesson",r.getString(1),"at",JdbcValues.timestamp(r,"completed_at")),uid);
    var dates=repository.findState4((r,n)->r.getObject(1,OffsetDateTime.class).atZoneSameInstant(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().toString(),uid).stream().distinct().toList();
    profile.put("history",history); profile.put("practiceDays",dates);
    Map<String,List<Integer>> linked=new LinkedHashMap<>(); Map<String,Boolean> completed=new LinkedHashMap<>();
    var rows=repository.findState5(uid);
    for(var row:rows) {
      String lesson=(String)row.get("lesson_id"); int stage=((Number)row.get("stage")).intValue();
      // The old Traversal course covered both DFS and BFS. Retain its original
      // completion row/score while exposing the current progress IDs.
      if(lesson.equals("tree-traversal")) {
        completed.put("tree-dfs",true); completed.put("tree-bfs",true); continue;
      }
      if(!s.catalog().isCurrent(lesson)) continue;
      if(lesson.startsWith("linked-")) linked.computeIfAbsent(lesson,k->new ArrayList<>()).add(stage);
      else completed.put(lesson,true);
    }
    linked.forEach((lesson,stages) -> {
      if(stages.containsAll(List.of(1,2,3))) completed.put(lesson,true);
    });
    return s.map("profile",profile,"completed",completed,"linkedLevels",linked);
  }

   public Object profile(Authentication auth,  Profile v) {
    String uid=user(auth);
    repository.updateProfile(v.name().trim(),v.avatar(),v.avatarImage(),uid);
    return state(uid);
  }

  
  
  public Object issueBubbleChallenge(Authentication auth,  String assignmentId) {
    String uid=user(auth);
    if(repository.findIssueBubbleChallenge(Integer.class)==0)
      throw ApiException.missing();
    var pool=new ArrayList<>(java.util.stream.IntStream.rangeClosed(1,19).boxed().toList());
    Collections.shuffle(pool,challengeRandom);
    List<Integer> input=new ArrayList<>(pool.subList(0,8));
    String difficulty="hard";
    Map<?,?> custom=null;
    if(assignmentId!=null) {
      var assignment=s.learnerAssignment(uid,assignmentId,"bubble");
      custom=(Map<?,?>)((Map<?,?>)assignment.get("lessonConfigs")).get("bubble");
      if(custom!=null) {
        if(custom.get("input") instanceof List<?> values) input=values.stream().map(n->((Number)n).intValue()).toList();
        if(custom.get("difficulty") instanceof String value) difficulty=value;
        else difficulty="easy";
        if(custom.get("input")==null) input=new ArrayList<>(pool.subList(0,difficulty.equals("easy")?5:difficulty.equals("medium")?7:8));
      }
    }
    int inversions=0;
    for(int i=0;i<input.size();i++)
      for(int j=i+1;j<input.size();j++)
        if(input.get(i)>input.get(j)) inversions++;
    if(custom==null && inversions<8) Collections.reverse(input);
    String id=s.id();
    repository.updateIssueBubbleChallenge(id,uid,s.encode(input),assignmentId,difficulty);
    return s.map("clientAttemptId",id,"input",input);
  }

   public Object complete(Authentication auth,  Completion v) {
    String uid=user(auth);
    if(!s.catalog().isCurrent(v.lessonId())) throw ApiException.missing();
    if(v.assignmentId()!=null) {
      var assignment=s.learnerAssignment(uid,v.assignmentId(),v.lessonId());
      if(((Map<?,?>)assignment.get("lessonConfigs")).containsKey(v.lessonId())) {
        var rules=repository.findComplete(v.lessonId());
        if(rules.isEmpty()) throw ApiException.missing();
        var required=new HashSet<>(prerequisites(v.lessonId()));
        var config=(Map<?,?>)s.decode((String)rules.getFirst().get("config"));
        if(config.get("prerequisites") instanceof List<?> extra) for(var lesson:extra) required.add((String)lesson);
        if(!((Map<?,?>)state(uid).get("completed")).keySet().containsAll(required)) throw ApiException.bad("Hãy hoàn thành bài tiên quyết trước.");
        if(v.stage()!=1) throw ApiException.bad("Chặng của bài giao không hợp lệ.");
        if(v.lessonId().equals("bubble")) verifyAssignedBubble(uid,v.clientAttemptId(),v.assignmentId());
        if(repository.findComplete2(Integer.class,v.assignmentId(),uid,v.lessonId())==0)
          repository.updateComplete(v.assignmentId(),uid,v.lessonId());
        return state(uid);
      }
    }
    var old=repository.findComplete3(uid,v.clientAttemptId().toString());
    if(!old.isEmpty()) {
      if(!old.getFirst().get("lesson_id").equals(v.lessonId()) || ((Number)old.getFirst().get("stage")).intValue()!=v.stage()) throw ApiException.bad("Mã lượt chơi đã được dùng cho bài khác.");
      return state(uid);
    }
    if(Catalog.currentLessons(v.lessonId()).size()>1)
      throw ApiException.bad("Hãy hoàn thành đủ ba thao tác của bài học này.");
    var lessons=repository.findComplete4(v.lessonId());
    if(lessons.isEmpty()) throw ApiException.missing();
    if(!v.lessonId().startsWith("linked-") && v.stage()!=1) throw ApiException.bad("Chặng học không hợp lệ.");
    if(v.lessonId().equals("bubble")) verifyBubbleCompletion(uid, v.clientAttemptId());
     var configured=(Map<String,Object>)s.decode((String)lessons.getFirst().get("config"));
    Set<String> prerequisites=new LinkedHashSet<>(prerequisites(v.lessonId()));
     var extra=(List<String>)configured.get("prerequisites"); prerequisites.addAll(extra);
     var completed=(Map<String,Boolean>)state(uid).get("completed");
    if(!completed.keySet().containsAll(prerequisites)) throw ApiException.bad("Hãy hoàn thành bài tiên quyết trước.");
    if(v.lessonId().startsWith("linked-") && v.stage()>1 && repository.findComplete5(Integer.class,uid,v.lessonId(),v.stage()-1)==0)
      throw ApiException.bad("Hãy hoàn thành chặng trước của bài học.");
    repository.updateComplete2(s.id(),uid,v.clientAttemptId().toString(),v.lessonId(),v.stage());
    if(!completed.containsKey(v.lessonId()) && repository.findComplete6(Integer.class,uid,v.lessonId(),v.stage())==0)
      repository.updateComplete3(s.id(),uid,v.lessonId(),v.stage());
     var updated=(Map<String,Boolean>)state(uid).get("completed");
    if(updated.containsKey(v.lessonId())) for(var assignment:repository.findComplete7((r,n)->s.assignment(r),uid)) {
       var ids=(List<String>)assignment.get("lessonIds");
      String due=Objects.toString(assignment.get("due"),"");
      if(!due.isEmpty() && LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).isAfter(LocalDate.parse(due))) continue;
      for(String assignedLesson:ids) {
        var required=Catalog.currentLessons(assignedLesson);
        var custom=(Map<?,?>)assignment.get("lessonConfigs");
        if(custom.containsKey(assignedLesson) || required.stream().anyMatch(custom::containsKey)) continue;
        boolean finished=assignedLesson.equals(v.lessonId())
            || required.contains(v.lessonId()) && updated.keySet().containsAll(required);
        if(finished && repository.findComplete8(Integer.class,assignment.get("id"),uid,assignedLesson)==0)
          repository.updateComplete4(assignment.get("id"),uid,assignedLesson);
      }
    }
    return state(uid);
  }

  public static List<String> prerequisites(String lesson) {
    for(var route:List.of(List.of("bubble","selection","insertion","merge","quick"),List.of("linear","binary"),List.of("linked-list","linked-traversal","linked-search","linked-insertion","linked-deletion","linked-reversal"),List.of("tree-basics","tree-dfs","tree-bfs","bst-search","bst-insert","bst-delete"),List.of("graph-basics","bfs","dfs","dijkstra"))) {
      int index=route.indexOf(lesson); if(index>=0) return route.subList(0,index);
    }
    return List.of();
  }

  private void verifyAssignedBubble(String uid, UUID attempt, String assignment) {
    var rows=repository.findVerifyAssignedBubble(attempt.toString(),uid);
    if(rows.isEmpty() || !assignment.equals(rows.getFirst().get("assignment_id")))
      throw ApiException.bad("Chưa có nhật ký hoàn thành hợp lệ cho bài giao này.");
  }

  private void verifyBubbleCompletion(String uid, UUID attemptId) {
    var records=repository.findVerifyBubbleCompletion(
        uid,attemptId.toString());
    if(records.isEmpty()) throw ApiException.bad("Chưa có nhật ký hoàn thành Bubble Sort hợp lệ.");
    var row=records.getFirst();
    if(row.get("assignment_id")!=null) {
      var configs=(Map<?,?>)s.decode(repository.findVerifyBubbleCompletion2(String.class,row.get("assignment_id")));
      if(configs.containsKey("bubble")) throw ApiException.bad("Lượt chơi tùy chỉnh chỉ ghi kết quả cho bài giao tương ứng.");
    }
    var metadata=(Map<?,?>)s.decode((String)row.get("metadata"));
    if(!"hard".equals(metadata.get("difficulty")) || metadata.get("activity")!=null
        || !(metadata.get("input") instanceof List<?> input) || input.size()!=8
        || new HashSet<>(input).size()!=8
        || input.stream().anyMatch(value -> !(value instanceof Integer n) || n<1 || n>19))
      throw ApiException.bad("Hãy hoàn thành thử thách Bubble Sort ở mức Khó.");
    if(!input.equals(s.decode((String)row.get("input_json"))))
      throw ApiException.bad("Mảng Bubble Sort không khớp đề máy chủ đã cấp.");
    Integer moves=repository.findVerifyBubbleCompletion3(
        Integer.class,uid,attemptId.toString());
    if(moves==0) throw ApiException.bad("Lượt Bubble Sort phải có thao tác đổi chỗ.");
  }

   public Object curriculum() {
    return s.map("topics",s.catalog().topics,"lessons",repository.findCurriculum((r,n)->s.map("id",r.getString(1),"name",r.getString(2),"status",r.getString(3),"config",s.decode(r.getString(4)))),"features",repository.findCurriculum2((r,n)->s.map("id",r.getString(1),"enabled",r.getBoolean(2))));
  }

   public Object leaderboard(Authentication auth, String period) {
    if(!leaderboardEnabled()) throw ApiException.missing();
    if(!Set.of("weekly","all-time").contains(period)) throw ApiException.bad("Thời gian xếp hạng không hợp lệ.");
    String uid=user(auth);
    Instant since=period.equals("weekly") ? LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant() : Instant.EPOCH;
    var rows=repository.findLeaderboard((r,n)->s.map("id",r.getString("account_id"),"name",r.getString("display_name"),"avatar",r.getString("avatar"),"avatarImage",r.getString("avatar_image"),"color","#a6e6d1","climb",0,"isPlayer",uid.equals(r.getString("account_id"))));
    for(var row:rows) {
      var first=repository.findLeaderboard2((r,n)->r.getObject("first_at",OffsetDateTime.class).toInstant(),row.get("id"));
      row.put("score",first.stream().filter(t->!t.isBefore(since)).count()*100);
    }
    rows.sort(Comparator.<Map<String,Object>>comparingLong(r->((Number)r.get("score")).longValue()).reversed().thenComparing(r->(String)r.get("id")));
    for(int i=0;i<rows.size();i++) rows.get(i).put("rank",i+1);
    var player=rows.stream().filter(r->Boolean.TRUE.equals(r.get("isPlayer"))).findFirst().orElseThrow();
    return s.map("entries",rows.stream().limit(100).toList(),"player",player,"period",period);
  }

  private boolean leaderboardEnabled() {
    return repository.findLeaderboardEnabled( Boolean.class)
      .stream().findFirst().orElse(true);
  }
}
