package edu.algoventure.dto.response;

import edu.algoventure.enums.AlgorithmDifficulty;
import edu.algoventure.enums.AlgorithmStatus;
import lombok.Value;

@Value
public class AlgorithmResponse {
  String id;
  String topicId;
  String name;
  AlgorithmDifficulty difficulty;
  AlgorithmStatus status;
  Object config;
}
