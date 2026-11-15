package edu.algoventure.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class AssignmentLessonId implements Serializable {
    private String assignmentId;
    private String lessonId;
}
