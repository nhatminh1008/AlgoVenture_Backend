package edu.algoventure.dto.response;

import lombok.Value;
import java.util.Map;

@Value
public class SystemSettingsResponse {
    String platformName;
    boolean maintenance;
    Map<String, String> topicNames;
}
