package edu.algoventure.dto.response;

import java.util.List;
import lombok.Value;

@Value
public class PracticeExerciseResponse {
  String id;
  int version;
  String lessonId;
  String kcId;
  String title;
  String description;
  String difficulty;
  List<Integer> input;
  String questionId;
}
