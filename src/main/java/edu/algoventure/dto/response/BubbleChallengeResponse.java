package edu.algoventure.dto.response;

import java.util.List;
import lombok.Value;

@Value
public class BubbleChallengeResponse {
  String clientAttemptId;
  List<Integer> input;
}
