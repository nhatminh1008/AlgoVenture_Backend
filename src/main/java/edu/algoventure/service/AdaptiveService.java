package edu.algoventure.service;

import edu.algoventure.exception.ApiException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.BubbleTrace;
import edu.algoventure.model.PracticeCatalog;
import edu.algoventure.repository.AdaptiveRepository;
import edu.algoventure.repository.UserRepository;

import edu.algoventure.service.PortalService;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdaptiveDtos.*;

@org.springframework.stereotype.Service
public class AdaptiveService {
  private final AdaptiveRepository repository;
  private final PortalService s;

  private final UserRepository users;

  private final PracticeCatalog catalog;

  private final AdaptiveGateway gateway;

  public AdaptiveService(PortalService s,UserRepository users,PracticeCatalog catalog,AdaptiveGateway gateway, AdaptiveRepository repository) { this.repository = repository; 
    this.s=s; this.users=users; this.catalog=catalog; this.gateway=gateway;
  }

  public String owner(Authentication auth) { return users.byEmail(auth.getName()).id(); }

  public List<PracticeCatalog.Exercise> eligible(String uid,UUID assignmentId) {
    if(assignmentId!=null) {
      var assignments=repository.findEligible(assignmentId.toString(),uid);
      if(assignments.isEmpty() || !((List<?>)s.decode((String)assignments.getFirst().get("lesson_ids"))).contains("bubble")) throw ApiException.missing();
    }
    // Bubble is foundation-first and has no built-in prerequisites; respect admin additions.
    var lessons=repository.findEligible2();
    if(lessons.isEmpty()) return List.of();
    var config=(Map<?,?>)s.decode((String)lessons.getFirst().get("config"));
    var prerequisites=(List<?>)config.get("prerequisites");
    if(prerequisites!=null) for(Object id:prerequisites)
      if(repository.findEligible3(Integer.class,uid,id)==0) return List.of();
    return catalog.all();
  }

  
  public Object exercises(Authentication auth, UUID assignmentId) {
    return s.map("exercises",eligible(owner(auth),assignmentId));
  }

  
  @Transactional
  public Object recommend(Authentication auth,  Recommend request) {
    String uid=owner(auth),context=s.encode(s.map("assignmentId",request.assignmentId()));
    repository.findRecommend(uid);
    var old=repository.findRecommend2(uid,request.clientRequestId().toString());
    if(!old.isEmpty()) {
      if(!old.getFirst().get("context_json").equals(context)) throw LearningLogService.conflict("Mã yêu cầu đã được dùng trong ngữ cảnh khác.");
      return s.decode((String)old.getFirst().get("response_json"));
    }
    var exercises=eligible(uid,request.assignmentId());
    // Arrival order is deterministic across offline attempts; sequence orders decisions within each upload.
    var rows=repository.findRecommend3(uid);
    Collections.reverse(rows);
    var history=new ArrayList<AdaptiveGateway.Observation>();
    for(var row:rows) {
      var e=(Map<?,?>)s.decode((String)row.get("evaluation"));
      if(!Boolean.TRUE.equals(e.get("firstResponse"))) continue;
      var before=(Map<?,?>)e.get("before");
      var items=((List<?>)before.get("items")).stream().map(o->{var item=(Map<?,?>)o; return new BubbleTrace.Item(((Number)item.get("id")).intValue(),((Number)item.get("value")).intValue());}).toList();
      var snapshot=new BubbleTrace.Snapshot(items,((Number)before.get("pair")).intValue(),((Number)before.get("end")).intValue(),((Number)before.get("pass")).intValue());
      history.add(new AdaptiveGateway.Observation(PracticeCatalog.questionId(snapshot),BubbleTrace.KNOWLEDGE_COMPONENT,Boolean.TRUE.equals(e.get("correct"))?1:0));
    }
    AdaptiveGateway.Result result;
    if(exercises.isEmpty()) result=AdaptiveGateway.unavailable("model_not_ready","no_eligible_exercises");
    else if(history.isEmpty()) result=AdaptiveGateway.unavailable("insufficient_history","no_observations");
    else result=gateway.recommend(new AdaptiveGateway.Request(1,history,exercises.stream().map(e->new AdaptiveGateway.Candidate(e.id(),e.questionId(),e.kcId())).toList()));
    String id=s.id();
    var response=s.map("id",id,"status",result.status(),"exerciseId",result.status().equals("ready")?result.exerciseId():null,
        "predictedCorrectness",result.status().equals("ready")?result.predictedCorrectness():null,
        "modelVersion",result.modelVersion(),"policyVersion",result.policyVersion(),"reasonCode",result.reasonCode(),
        "predictionTarget","first_swap_opportunity","observationCount",history.size(),
        "historyUsed",result.historyUsed(),"historySkipped",result.historySkipped());
    repository.updateRecommend(id,uid,request.clientRequestId().toString(),context,s.encode(response));
    return response;
  }
}
