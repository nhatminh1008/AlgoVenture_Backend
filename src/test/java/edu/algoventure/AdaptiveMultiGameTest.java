package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.dto.request.RecommendPracticeRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;
import edu.algoventure.enums.AlgorithmDifficulty;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.AdaptiveGateway;
import edu.algoventure.model.*;
import edu.algoventure.repository.*;
import edu.algoventure.service.*;
import edu.algoventure.service.impl.AdaptiveServiceImpl;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** In-memory service tests: no database and no trained-model quality claims. */
class AdaptiveMultiGameTest {
  final ObjectMapper json = new ObjectMapper();
  final PortalService portal = mock(PortalService.class);
  final AccountService users = mock(AccountService.class);
  final CatalogService curriculum = mock(CatalogService.class);
  final PracticeCatalogService catalog = mock(PracticeCatalogService.class);
  final AdaptiveGateway gateway = mock(AdaptiveGateway.class);
  final GameFeatures features = mock(GameFeatures.class);
  final AccountRepository accounts = mock(AccountRepository.class);
  final AlgorithmRepository algorithms = mock(AlgorithmRepository.class);
  final AssignmentRepository assignments = mock(AssignmentRepository.class);
  final CompletionRecordRepository completions = mock(CompletionRecordRepository.class);
  final LearningInteractionRepository interactions = mock(LearningInteractionRepository.class);
  final AdaptiveRecommendationRepository recommendations = mock(AdaptiveRecommendationRepository.class);
  final TransactionTemplate transaction = mock(TransactionTemplate.class);
  final Authentication auth = mock(Authentication.class);
  AdaptiveServiceImpl service;

  @BeforeEach void setup() {
    service = new AdaptiveServiceImpl(portal,users,catalog,gateway,features,accounts,algorithms,
        assignments,completions,interactions,recommendations,transaction);
    when(portal.catalog()).thenReturn(curriculum);
    when(curriculum.isCurrent(anyString())).thenReturn(true);
    when(portal.decode(anyString())).thenAnswer(i -> json.readValue(i.getArgument(0,String.class),Object.class));
    when(portal.decode(anyString(),eq(JsonNode.class))).thenAnswer(i -> json.readTree(i.getArgument(0,String.class)));
    when(portal.decode(anyString(),eq(PracticeRecommendationResponse.class))).thenAnswer(i ->
        json.readValue(i.getArgument(0,String.class),PracticeRecommendationResponse.class));
    when(portal.encode(any())).thenAnswer(i -> json.writeValueAsString(i.getArgument(0)));
    when(portal.map(any(Object[].class))).thenAnswer(i -> {
      Object[] pairs = i.getArguments();
      var result = new LinkedHashMap<String,Object>();
      for (int n=0;n<pairs.length;n+=2) result.put(pairs[n].toString(),pairs[n+1]);
      return result;
    });
    when(portal.id()).thenReturn(UUID.randomUUID().toString());
    when(auth.getName()).thenReturn("learner@example.test");
    when(users.byEmail(anyString())).thenReturn(AccountResponse.builder().id("learner").build());
    when(accounts.lockById("learner")).thenReturn(Optional.of(new Account()));
    when(transaction.execute(any())).thenAnswer(i ->
        ((TransactionCallback<?>)i.getArgument(0)).doInTransaction(mock(TransactionStatus.class)));
    publish("linear");
  }

  void publish(String lesson) {
    when(algorithms.findByIdAndStatus(lesson,AlgorithmStatus.PUBLISHED)).thenReturn(Optional.of(
        new Algorithm(lesson,"test-topic",lesson,AlgorithmDifficulty.EASY,AlgorithmStatus.PUBLISHED,"{}")));
  }

  ObjectNode evaluation(char hash, boolean correct) {
    var value = json.createObjectNode();
    value.put("schemaVersion",1).put("lessonId","linear").put("stage",1)
        .put("encodingVersion","game-state-v1").put("predictionTarget","next_action")
        .put("kcId","linear.next_action.v1").put("questionId","game-state-v1:"+String.valueOf(hash).repeat(64))
        .put("serverVerified",true).put("firstResponse",true).put("correct",correct)
        .put("inputVerified",false).put("inputProvenance","validated_client_snapshot");
    value.set("inputSnapshot",json.valueToTree(Map.of("inputList",List.of(3,1,2),"searchTarget",1)));
    value.set("acceptedActions",json.createArrayNode());
    return value;
  }

  @Test void genericHistoryFiltersUnverifiedRetriesAndUsesExactReviewStates() {
    var first = evaluation('a',false);
    var second = evaluation('b',true);
    var unverified = evaluation('c',true).put("serverVerified",false);
    var retry = evaluation('d',true).put("firstResponse",false);
    var wrongLesson = evaluation('e',true).put("lessonId","binary");
    when(interactions.findRecentEvaluations(eq("learner"),eq("linear"),any()))
        .thenReturn(List.of(wrongLesson.toString(),retry.toString(),unverified.toString(),second.toString(),first.toString()));
    when(gateway.recommend(any())).thenAnswer(i -> {
      AdaptiveGateway.Request request = i.getArgument(0);
      return new AdaptiveGateway.Result("ready",request.getCandidates().getFirst().getId(),.68,"test-model",
          "target-correctness-v1:0.70","experimental_target_correctness",2,0,"next_action","game-state-v1",
          "linear","linear-model",false);
    });
    var response = service.recommend(auth,new RecommendPracticeRequest(UUID.randomUUID(),null,"linear"));
    var sent = ArgumentCaptor.forClass(AdaptiveGateway.Request.class);
    verify(gateway).recommend(sent.capture());
    assertEquals("linear",sent.getValue().getLessonId());
    assertEquals("game-state-v1",sent.getValue().getEncodingVersion());
    assertEquals(List.of(0,1),sent.getValue().getHistory().stream().map(AdaptiveGateway.Observation::getResponse).toList());
    assertEquals(List.of(second.path("questionId").asText(),first.path("questionId").asText()),
        sent.getValue().getCandidates().stream().map(AdaptiveGateway.Candidate::getQuestionId).toList());
    assertEquals("review_state",response.getCandidateKind());
    assertEquals("next_action",response.getPredictionTarget());
    var exercises = service.exercises(auth,null,"linear").getExercises();
    assertEquals(2,exercises.size());
    assertNull(exercises.getFirst().getInput());
    assertEquals(second.path("inputSnapshot"),exercises.getFirst().getInputSnapshot());
    assertEquals(second.path("acceptedActions"),exercises.getFirst().getAcceptedActions());
    assertFalse(exercises.getFirst().getInputVerified());
    verifyNoInteractions(catalog);
    verify(interactions,never()).findRecentBubbleEvaluations(anyString(),any());
  }

  @Test void missingGenericHistoryReturnsExplicitNotReadyWithoutBorrowingBubble() {
    var response = service.recommend(auth,new RecommendPracticeRequest(UUID.randomUUID(),null,"linear"));
    assertEquals("insufficient_history",response.getStatus());
    assertEquals("no_verified_observations",response.getReasonCode());
    assertNull(response.getPredictedCorrectness());
    assertEquals("linear",response.getLessonId());
    verifyNoInteractions(gateway,catalog);
  }

  @Test void assignmentMembershipAndPrerequisitesAreScopedToSelectedLesson() {
    UUID assignmentId = UUID.randomUUID();
    when(assignments.findActiveForLearner(assignmentId.toString(),"learner",AssignmentStatus.ACTIVE))
        .thenReturn(Optional.of(new Assignment(assignmentId.toString(), "class",
            new edu.algoventure.model.AssignmentTemplate("template", "teacher", "title", "", "[\"linear\"]", "{}"),
            AssignmentStatus.ACTIVE, null, List.of("learner"), null)));
    assertDoesNotThrow(() -> service.eligible("learner",assignmentId,"linear"));
    assertThrows(ResourceNotFoundException.class,() -> service.eligible("learner",assignmentId,"binary"));
    publish("binary");
    assertTrue(service.eligible("learner",null,"binary").isEmpty());
    verify(interactions,never()).findRecentEvaluations(eq("learner"),eq("binary"),any());
    when(completions.findAllByUserIdOrderByLessonIdAscStageAsc("learner")).thenReturn(List.of(
        new CompletionRecord("completion","learner","linear",1,Instant.now())));
    service.eligible("learner",null,"binary");
    verify(interactions).findRecentEvaluations(eq("learner"),eq("binary"),any());
  }

  @Test void idempotencyCannotReuseAnotherLessonsRequest() {
    UUID requestId = UUID.randomUUID();
    when(recommendations.findByUserIdAndClientRequestId("learner",requestId.toString())).thenReturn(Optional.of(
        new AdaptiveRecommendation("recommendation","learner",requestId.toString(),
            "{\"assignmentId\":null,\"lessonId\":\"binary\"}","{}",Instant.now())));
    assertThrows(ApplicationException.class,() -> service.recommend(auth,new RecommendPracticeRequest(requestId,null,"linear")));
    verifyNoInteractions(gateway,interactions);
  }
}
