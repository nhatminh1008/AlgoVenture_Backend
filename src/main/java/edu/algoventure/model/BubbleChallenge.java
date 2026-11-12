package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "bubble_challenges")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BubbleChallenge {
  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Column(name = "input_json", nullable = false, columnDefinition = "text")
  private String inputJson;

  @Column(name = "assignment_id", nullable = true, length = 36)
  private String assignmentId;

  @Column(name = "difficulty", nullable = false, length = 10)
  private String difficulty;

  public BubbleChallenge(String id, String userId, String inputJson, String assignmentId, String difficulty) {
    this.id = id;
    this.userId = userId;
    this.inputJson = inputJson;
    this.assignmentId = assignmentId;
    this.difficulty = difficulty;
  }
}
