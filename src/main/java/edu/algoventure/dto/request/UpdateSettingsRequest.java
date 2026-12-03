package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class UpdateSettingsRequest {
    @Size(max = 100)
    private String platformName;
    private Boolean maintenance;
    private Map<String, @NotBlank @Size(max = 100) String> topicNames;
    @Size(max = 500)
    private String maintenanceReason;
    private OffsetDateTime maintenanceEstimatedEndAt;

    public UpdateSettingsRequest(String platformName, boolean maintenance, Map<String, String> topicNames) {
        this.platformName = platformName;
        this.maintenance = maintenance;
        this.topicNames = topicNames;
    }
}
