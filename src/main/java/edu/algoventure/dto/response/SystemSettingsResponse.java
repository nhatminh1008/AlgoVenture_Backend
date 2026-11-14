package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class SystemSettingsResponse {
    String platformName;
    boolean maintenance;
    java.util.Map<String, String> topicNames;
}
