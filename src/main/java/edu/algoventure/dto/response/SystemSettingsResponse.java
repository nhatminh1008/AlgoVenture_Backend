package edu.algoventure.dto.response;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Value;

@Value
@AllArgsConstructor
public class SystemSettingsResponse {
    String platformName;
    boolean maintenance;
    Map<String, String> topicNames;
    MaintenanceState maintenanceState;
    String maintenanceUpdatedBy;

    public SystemSettingsResponse(String platformName, boolean maintenance, Map<String, String> topicNames) {
        this(platformName, maintenance, topicNames, new MaintenanceState(maintenance, null, null, null, null), null);
    }
}
