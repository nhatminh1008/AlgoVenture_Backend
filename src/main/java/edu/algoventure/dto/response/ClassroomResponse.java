package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class ClassroomResponse {
  String id;
  String inviteCode;
  String instructorId;
  String name;
  String description;
  String topicId;
  String level;
  String createdAt;
  @JsonInclude(JsonInclude.Include.NON_NULL)
  String archivedAt;
}
