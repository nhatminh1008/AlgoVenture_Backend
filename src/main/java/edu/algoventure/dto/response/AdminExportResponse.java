package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class AdminExportResponse {
    String exportedAt;
    List<AccountResponse> users;
    List<ClassroomResponse> classrooms;
    AdminAnalyticsResponse analytics;
    SystemSettingsResponse settings;
}
