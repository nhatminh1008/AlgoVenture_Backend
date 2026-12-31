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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer correctCount;
    int total;
    int scorePercent;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer earnedPoints;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer maxPoints;
    double score;
    String reason;

    @JsonCreator
    public QuizSubmissionResponse(@JsonProperty("id") String id,
                                  @JsonProperty("assignmentId") String assignmentId,
                                  @JsonProperty("submittedAt") String submittedAt,
                                  @JsonProperty("answers") List<QuizSubmissionAnswerResponse> answers,
                                  @JsonProperty("correctCount") Integer correctCount,
                                  @JsonProperty("total") int total,
                                  @JsonProperty("scorePercent") int scorePercent,
                                  @JsonProperty("earnedPoints") Integer earnedPoints,
                                  @JsonProperty("maxPoints") Integer maxPoints,
                                  @JsonProperty("score") Double score,
                                  @JsonProperty("reason") String reason) {
        this.id = id;
        this.assignmentId = assignmentId;
        this.submittedAt = submittedAt;
        this.answers = answers;
        this.correctCount = correctCount;
        this.total = total;
        this.scorePercent = scorePercent;
        this.earnedPoints = earnedPoints;
        this.maxPoints = maxPoints;
        this.score = earnedPoints != null && maxPoints != null && maxPoints > 0
                ? Math.round(earnedPoints * 10000.0 / maxPoints) / 100.0
                : score == null ? scorePercent : score;
        this.reason = reason == null ? "SUBMITTED" : reason;
    }

    public QuizSubmissionResponse visible(boolean published, boolean canceled) {
        if (published && !canceled) return this;
        return new QuizSubmissionResponse(id, assignmentId, submittedAt, List.of(), null, total,
                canceled ? 0 : scorePercent, null, null, canceled ? 0.0 : score, canceled ? "CANCELED" : reason);
    }
}
