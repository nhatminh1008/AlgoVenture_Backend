package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "system_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SystemSetting {
    @Id
    @Column(name = "id", nullable = false)
    private Integer id;

    @Column(name = "platform_name", nullable = false, length = 100)
    private String platformName;

    @Column(name = "maintenance", nullable = false)
    private boolean maintenance;

    @Column(name = "topic_names", nullable = false, columnDefinition = "text")
    private String topicNames;

    @Column(name = "maintenance_reason", length = 500)
    private String maintenanceReason;
    @Column(name = "maintenance_started_at")
    private OffsetDateTime maintenanceStartedAt;
    @Column(name = "maintenance_estimated_end_at")
    private OffsetDateTime maintenanceEstimatedEndAt;
    @Column(name = "maintenance_updated_at")
    private OffsetDateTime maintenanceUpdatedAt;
    @Column(name = "maintenance_updated_by", length = 36)
    private String maintenanceUpdatedBy;

    public void updateTopics(String topicNames) { this.topicNames = topicNames; }

    public void updateMaintenance(boolean enabled, String reason, OffsetDateTime estimatedEndAt,
                                  OffsetDateTime changedAt, String actor) {
        if (enabled && !maintenance) maintenanceStartedAt = changedAt;
        maintenance = enabled;
        if (enabled) {
            maintenanceReason = reason;
            maintenanceEstimatedEndAt = estimatedEndAt;
        }
        maintenanceUpdatedAt = changedAt;
        maintenanceUpdatedBy = actor;
    }
}
