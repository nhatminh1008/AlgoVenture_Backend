package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

import lombok.Value;

@Value
public class QuizSubmissionResponse {
    String id;
    String assignmentId;
    String submittedAt;
    List<QuizSubmissionAnswerResponse> answers;
    int correctCount;
    int total;
    int scorePercent;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer earnedPoints;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer maxPoints;

    @JsonCreator
    public QuizSubmissionResponse(@JsonProperty("id") String id,
                                  @JsonProperty("assignmentId") String assignmentId,
                                  @JsonProperty("submittedAt") String submittedAt,
                                  @JsonProperty("answers") List<QuizSubmissionAnswerResponse> answers,
                                  @JsonProperty("correctCount") int correctCount,
                                  @JsonProperty("total") int total,
                                  @JsonProperty("scorePercent") int scorePercent,
                                  @JsonProperty("earnedPoints") Integer earnedPoints,
                                  @JsonProperty("maxPoints") Integer maxPoints) {
        this.id = id;
        this.assignmentId = assignmentId;
        this.submittedAt = submittedAt;
        this.answers = answers;
        this.correctCount = correctCount;
        this.total = total;
        this.scorePercent = scorePercent;
        this.earnedPoints = earnedPoints;
        this.maxPoints = maxPoints;
    }
}
