package edu.algoventure.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class LearningInteractionId implements Serializable {
    private String userId;
    private String clientAttemptId;
    private int sequenceNo;
}
