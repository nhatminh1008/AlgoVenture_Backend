package edu.algoventure;
import edu.algoventure.service.*;
import edu.algoventure.repository.*;
import edu.algoventure.model.*;
import edu.algoventure.exception.*;
import edu.algoventure.security.*;
import edu.algoventure.integration.*;


import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class AdaptiveGatewayTest {
  final ObjectMapper json=new ObjectMapper();
  final AdaptiveGateway.Request request=new AdaptiveGateway.Request(1,"first_swap_opportunity","bubble-board-v1",
      List.of(new AdaptiveGateway.Observation("known","bubble.next_swap.v1",1)),
      List.of(new AdaptiveGateway.Candidate("exercise","known","bubble.next_swap.v1")));

  @Test void experimentalWireResponsePreservesDisclosure() throws Exception {
    var response=new AdaptiveGateway.Result("ready","exercise",.68,"bubble-experimental-test",
        "target-correctness-v1:0.70","experimental_target_correctness",1,0,
        "first_swap_opportunity","bubble-board-v1");
    assertEquals(response,call(response));
  }

  @Test void inconsistentExperimentalCountsNeverBecomeReady() throws Exception {
    for(Integer skipped:Arrays.asList(null,-1,1,Integer.MAX_VALUE)) {
      var response=new AdaptiveGateway.Result("ready","exercise",.68,"bubble-experimental-test",
          "target-correctness-v1:0.70","experimental_target_correctness",1,skipped,
          "first_swap_opportunity","bubble-board-v1");
      assertEquals("invalid_model_response",call(response).getReasonCode());
    }
  }

  @Test void mismatchedModelContractNeverBecomesReady() throws Exception {
    var response=new AdaptiveGateway.Result("ready","exercise",.68,"model-test",
        "target-correctness-v1:0.70","target_correctness",null,null,
        "next_graph_node","graph-state-v1");
    assertEquals("invalid_model_response",call(response).getReasonCode());
  }

  @Test void genericLessonContractCrossesHttpAndCannotReceiveAnotherLesson() throws Exception {
    var generic = new AdaptiveGateway.Request(1,"next_action","game-state-v1",
        List.of(new AdaptiveGateway.Observation("state","linear.next_action.v1",0)),
        List.of(new AdaptiveGateway.Candidate("review-state","state","linear.next_action.v1")),"linear");
    var response = new AdaptiveGateway.Result("ready","review-state",.68,"generic-experimental-test",
        "target-correctness-v1:0.70","experimental_target_correctness",1,0,
        "next_action","game-state-v1","linear","linear-model",false);
    assertEquals(response,call(response,generic,false));
    response.setLessonId("binary");
    assertEquals("invalid_model_response",call(response,generic,false).getReasonCode());
    response.setLessonId(null);
    assertEquals("invalid_model_response",call(response,generic,false).getReasonCode());
  }

  @Test void syntheticTransportArtifactRequiresExplicitBackendOptIn() throws Exception {
    var response = new AdaptiveGateway.Result("ready","exercise",.7,"synthetic-transport-test",
        "target-correctness-v1:0.70","synthetic_transport_test",1,0,
        "first_swap_opportunity","bubble-board-v1","bubble","synthetic-test",true);
    assertEquals("test_artifact_not_allowed",call(response).getReasonCode());
    assertEquals(response,call(response,request,true));
    response.setHistoryUsed(0);
    assertEquals("invalid_model_response",call(response,request,true).getReasonCode());
  }

  @Test void configuredSimpleKtRejectsDifferentOrUndeclaredArchitecture() throws Exception {
    var response = new AdaptiveGateway.Result("ready","exercise",.72,"simplekt-pilot",
        "target-correctness-v1:0.70","experimental_target_correctness",1,0,
        "first_swap_opportunity","bubble-board-v1","bubble","bubble-simplekt",false);
    for (String architecture : Arrays.asList(null, "bubble-logistic-features-v1")) {
      response.setModelArchitecture(architecture);
      var rejected = call(response,request,false,"simplekt");
      assertEquals("model_not_ready",rejected.getStatus());
      assertEquals("unexpected_model_architecture",rejected.getReasonCode());
      assertNull(rejected.getPredictedCorrectness());
    }
    response.setModelArchitecture("simplekt");
    assertEquals(response,call(response,request,false,"simplekt"));
  }

  @Test void configuredSimpleKtStillRequiresTargetCorrectnessSeventyPercent() throws Exception {
    var response = new AdaptiveGateway.Result("ready","exercise",.72,"simplekt-pilot",
        "target-correctness-v1:0.80","experimental_target_correctness",1,0,
        "first_swap_opportunity","bubble-board-v1","bubble","bubble-simplekt",false);
    response.setModelArchitecture("simplekt");
    assertEquals("invalid_model_response",call(response,request,false,"simplekt").getReasonCode());
  }

  @Test void referencePredictionsMustMatchTheRequestedBankAndSelectedProbability() throws Exception {
    var response = new AdaptiveGateway.Result("ready","exercise",.72,"simplekt-pilot",
        "target-correctness-v1:0.70","experimental_target_correctness",1,0,
        "first_swap_opportunity","bubble-board-v1","bubble","simplekt",false,"simplekt");
    for (var prediction : List.of(
        new AdaptiveGateway.CandidatePrediction("exercise","wrong","bubble.next_swap.v1",.72),
        new AdaptiveGateway.CandidatePrediction("exercise","known","wrong",.72),
        new AdaptiveGateway.CandidatePrediction("exercise","known","bubble.next_swap.v1",.95),
        new AdaptiveGateway.CandidatePrediction("exercise","known","bubble.next_swap.v1",Double.NaN))) {
      response.setCandidatePredictions(List.of(prediction));
      assertEquals("invalid_model_response",call(response,request,false,"simplekt").getReasonCode());
    }
    response.setCandidatePredictions(List.of());
    assertEquals("invalid_model_response",call(response,request,false,"simplekt").getReasonCode());
    response.setCandidatePredictions(List.of(new AdaptiveGateway.CandidatePrediction("exercise","known","bubble.next_swap.v1",.72)));
    response.setExperimental(true);
    response.setQualityValidated(false);
    assertEquals(response,call(response,request,false,"simplekt"));
  }

  AdaptiveGateway.Result call(AdaptiveGateway.Result result) throws Exception {
    return call(result, request, false);
  }

  @Test void onlyFocusedRequestsCanReceiveScoresForASubsetOfCandidates() throws Exception {
    var input = new AdaptiveGateway.Request(1, "first_swap_opportunity", "bubble-board-v1",
        request.getHistory(), List.of(request.getCandidates().getFirst(),
            new AdaptiveGateway.Candidate("unknown-exercise", "unknown", "bubble.next_swap.v1")),
        "bubble", "minigame");
    var response = new AdaptiveGateway.Result("ready", "exercise", .72, "fixture",
        "target-correctness-v1:0.70", "experimental_target_correctness", 1, 0,
        "first_swap_opportunity", "bubble-board-v1", "bubble", "simplekt", false, "simplekt");
    response.setCandidatePredictions(List.of(new AdaptiveGateway.CandidatePrediction("exercise", "known", "bubble.next_swap.v1", .72)));
    assertEquals("invalid_model_response", call(response, input, false).getReasonCode());
    input.setAllowUnmappedCandidates(true);
    assertEquals(response, call(response, input, false));
    response.setCandidatePredictions(null);
    assertEquals("invalid_model_response", call(response, input, false).getReasonCode());
  }

  AdaptiveGateway.Result call(AdaptiveGateway.Result result, AdaptiveGateway.Request input, boolean allowTest) throws Exception {
    return call(result,input,allowTest,"");
  }

  AdaptiveGateway.Result call(AdaptiveGateway.Result result, AdaptiveGateway.Request input, boolean allowTest,
                              String expectedArchitecture) throws Exception {
    // Blocking loopback socket avoids the Windows AF_UNIX selector restriction.
    try(var server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(4000);
      var served=CompletableFuture.runAsync(()->{
        try(var socket=server.accept()) {
          socket.setSoTimeout(4000);
          var reader=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
          String line; int length=0;
          while((line=reader.readLine())!=null && !line.isEmpty())
            if(line.toLowerCase(Locale.ROOT).startsWith("content-length:")) length=Integer.parseInt(line.substring(15).trim());
          var body = new StringBuilder();
          for(int i=0;i<length;i++) {
            int character = reader.read();
            if(character==-1) throw new EOFException("Truncated request");
            body.append((char)character);
          }
          assertEquals(json.valueToTree(input),json.readTree(body.toString()));
          byte[] bytes=json.writeValueAsBytes(result);
          var output=socket.getOutputStream();
          output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+bytes.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
          output.write(bytes); output.flush();
        } catch(Exception e) { throw new CompletionException(e); }
      });
      var response=new AdaptiveGateway("http://127.0.0.1:"+server.getLocalPort(),json,allowTest,expectedArchitecture).recommend(input);
      served.get(5,TimeUnit.SECONDS);
      return response;
    }
  }
}
