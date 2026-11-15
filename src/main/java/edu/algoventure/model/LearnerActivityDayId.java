package edu.algoventure.model;

import java.io.Serializable;
import java.time.LocalDate;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class LearnerActivityDayId implements Serializable {
    private String userId;
    private LocalDate activityDate;
}
