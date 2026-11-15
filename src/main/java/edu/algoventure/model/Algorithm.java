package edu.algoventure.model;

import edu.algoventure.enums.AlgorithmDifficulty;

import edu.algoventure.enums.AlgorithmStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "algorithms")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class Algorithm {
    @Id
    @Column(length = 50)
    private String id;
    @Column(name = "topic_id", nullable = false, length = 40)
    private String topicId;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(nullable = false, length = 20)
    private AlgorithmDifficulty difficulty;
    @Column(nullable = false, length = 20)
    private AlgorithmStatus status;
    @Column(nullable = false, columnDefinition = "text")
    private String config;

    public void configure(String name, AlgorithmDifficulty difficulty, AlgorithmStatus status, String config) {
        this.name = name;
        this.difficulty = difficulty;
        this.status = status;
        this.config = config;
    }
}
