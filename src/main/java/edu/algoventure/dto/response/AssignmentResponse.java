package edu.algoventure.dto.response;

import java.util.List;
import java.util.Map;
import lombok.Value;

@Value
public class AssignmentResponse {
  String id;
  String classId;
  String title;
  String description;
  String status;
  String due;
  List<String> lessonIds;
  Map<String, Map<String, Object>> lessonConfigs;
}
