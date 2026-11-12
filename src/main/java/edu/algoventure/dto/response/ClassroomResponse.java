package edu.algoventure.dto.response;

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
}
