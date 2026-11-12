package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class LearnerClassResponse {
  String id;
  String title;
  String instructorName;
  String joinedAt;
}
