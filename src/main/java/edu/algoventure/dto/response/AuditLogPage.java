package edu.algoventure.dto.response;

import java.util.List;

public record AuditLogPage(List<AuditLogResponse> events, boolean hasNext) {}
