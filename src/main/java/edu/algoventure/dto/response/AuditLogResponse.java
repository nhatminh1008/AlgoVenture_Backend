package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class AuditLogResponse {
  String action;
  String createdAt;
  String actor;
}
