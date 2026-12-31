package edu.algoventure.dto.response;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class AssignmentResponse {
  String id;
  String classId;
  String title;
  String description;
  String status;
  String due;
  @JsonFormat(shape = JsonFormat.Shape.STRING)
  LocalTime dueTime;
  Integer maxAttempts;
  Boolean allowRetake;
  List<String> lessonIds;
  Map<String, Map<String, Object>> lessonConfigs;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  String archivedAt;
  String assignmentTemplateId;
  int recipientCount;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  String parentId;
}
