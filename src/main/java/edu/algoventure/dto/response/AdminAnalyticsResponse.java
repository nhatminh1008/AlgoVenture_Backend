package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class AdminAnalyticsResponse {
    AnalyticsCountsResponse counts;
    List<RoleCountResponse> roles;
    List<AuditLogResponse> logs;
    boolean learningResultsAvailable;
    boolean interactionLogsAvailable;
    List<String> eventKinds;
}
