package edu.algoventure.model;

import edu.algoventure.enums.AlgorithmDifficulty;

import edu.algoventure.enums.AlgorithmStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "algorithms")
@Getter
@NoArgsConstructor
public class Algorithm {
    @Id
    @Column(length = 50)
    private String id;
    @Column(name = "topic_id", nullable = false, length = 40)
    private String topicId;
    @Column(nullable = false, length = 100, updatable = false)
    private String name;
    @Column(nullable = false, length = 20)
    private AlgorithmDifficulty difficulty;
    @Column(nullable = false, length = 20)
    private AlgorithmStatus status;
    @Column(nullable = false, columnDefinition = "text")
    private String config;
    @Column(name = "maintenance_estimated_end_at")
    private java.time.Instant maintenanceEstimatedEndAt;
    @Column(name = "scene_version", nullable = false)
    private int sceneVersion = 1;
    @Column(name = "minimum_scene_version", nullable = false)
    private int minimumSceneVersion = 1;

    public Algorithm(String id, String topicId, String name, AlgorithmDifficulty difficulty,
                     AlgorithmStatus status, String config) {
        this.id = id;
        this.topicId = topicId;
        this.name = name;
        configure(difficulty, status, config);
    }

    public void updateScene(int version, boolean compatible, java.time.Instant estimatedEnd) {
        sceneVersion = version;
        if (!compatible) minimumSceneVersion = version;
        maintenanceEstimatedEndAt = estimatedEnd;
    }

    public void configure(AlgorithmDifficulty difficulty, AlgorithmStatus status, String config) {
        this.difficulty = difficulty;
        this.status = status;
        this.config = config;
    }
}
