package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

import lombok.Value;

@Value
public class QuizQuestionResponse {
    String id;
    String prompt;
    List<QuizOptionResponse> options;
    String correctOptionId;
    String explanation;
    int points;

    @JsonCreator
    public QuizQuestionResponse(@JsonProperty("id") String id,
                                @JsonProperty("prompt") String prompt,
                                @JsonProperty("options") List<QuizOptionResponse> options,
                                @JsonProperty("correctOptionId") String correctOptionId,
                                @JsonProperty("explanation") String explanation,
                                @JsonProperty("points") int points) {
        this.id = id;
        this.prompt = prompt;
        this.options = options;
        this.correctOptionId = correctOptionId;
        this.explanation = explanation;
        this.points = points;
    }
}
