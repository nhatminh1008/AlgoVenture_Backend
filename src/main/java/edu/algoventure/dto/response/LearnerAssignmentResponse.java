package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.Value;

@Value
public class LearnerAssignmentResponse {
  String id;
  String classroomId;
  String title;
  String description;
  String dueAt;
  String kind;
  List<String> lessonIds;
  List<LearnerQuestionResponse> questions;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  Map<String, Map<String, Object>> lessonConfigs;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  List<String> completedLessonIds;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  Map<String, List<Integer>> linkedLevels;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  String archivedAt;
  boolean preciseDeadline;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  Integer maxAttempts;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  Boolean allowRetake;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  Map<String, Set<Integer>> startedLessonStages;
}
