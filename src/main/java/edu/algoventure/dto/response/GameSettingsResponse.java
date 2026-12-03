package edu.algoventure.dto.response;

import java.util.Map;

public record GameSettingsResponse(String platformName, boolean maintenance, Map<String, String> topicNames,
                                   Map<String, Boolean> achievementAvailability, MaintenanceState maintenanceState) {
    public GameSettingsResponse(String platformName, boolean maintenance, Map<String, String> topicNames,
                                Map<String, Boolean> achievementAvailability) {
        this(platformName, maintenance, topicNames, achievementAvailability,
                new MaintenanceState(maintenance, null, null, null, null));
    }
}
