package edu.algoventure.model;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class AssignmentProgressId implements Serializable {
  private String assignmentId;
  private String userId;
  private String lessonId;
  @Override public boolean equals(Object other) {
    if (!(other instanceof AssignmentProgressId value)) return false;
    return Objects.equals(assignmentId, value.assignmentId)
        && Objects.equals(userId, value.userId)
        && Objects.equals(lessonId, value.lessonId);
  }
  @Override public int hashCode() { return Objects.hash(assignmentId, userId, lessonId); }
}
