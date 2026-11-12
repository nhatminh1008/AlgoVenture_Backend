package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Value;

@Value
public class PracticeRecommendationResponse {
  String id;
  String status;
  String exerciseId;
  Double predictedCorrectness;
  String modelVersion;
  String policyVersion;
  String reasonCode;
  String predictionTarget;
  int observationCount;
  Integer historyUsed;
  Integer historySkipped;

  @JsonCreator
  public PracticeRecommendationResponse(@JsonProperty("id") String id,
      @JsonProperty("status") String status,
      @JsonProperty("exerciseId") String exerciseId,
      @JsonProperty("predictedCorrectness") Double predictedCorrectness,
      @JsonProperty("modelVersion") String modelVersion,
      @JsonProperty("policyVersion") String policyVersion,
      @JsonProperty("reasonCode") String reasonCode,
      @JsonProperty("predictionTarget") String predictionTarget,
      @JsonProperty("observationCount") int observationCount,
      @JsonProperty("historyUsed") Integer historyUsed,
      @JsonProperty("historySkipped") Integer historySkipped) {
    this.id = id;
    this.status = status;
    this.exerciseId = exerciseId;
    this.predictedCorrectness = predictedCorrectness;
    this.modelVersion = modelVersion;
    this.policyVersion = policyVersion;
    this.reasonCode = reasonCode;
    this.predictionTarget = predictionTarget;
    this.observationCount = observationCount;
    this.historyUsed = historyUsed;
    this.historySkipped = historySkipped;
  }
}
