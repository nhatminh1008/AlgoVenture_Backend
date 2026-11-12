package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class LearningObservationResponse {
  String eventId;
  int sequence;
  String occurredAt;
  String receivedAt;
  int elapsedMs;
  String kcId;
  int response;
  Integer opportunity;
}
