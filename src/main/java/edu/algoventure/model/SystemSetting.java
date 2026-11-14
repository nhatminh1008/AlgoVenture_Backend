package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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

    public void update(String platformName, boolean maintenance, String topicNames) {
        this.platformName = platformName;
        this.maintenance = maintenance;
        this.topicNames = topicNames;
    }
}
