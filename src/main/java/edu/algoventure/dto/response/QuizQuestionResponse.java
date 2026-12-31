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
    List<String> correctOptionIds;
    String explanation;
    int points;

    @JsonCreator
    public QuizQuestionResponse(@JsonProperty("id") String id,
                                @JsonProperty("prompt") String prompt,
                                @JsonProperty("options") List<QuizOptionResponse> options,
                                @JsonProperty("correctOptionId") String correctOptionId,
                                @JsonProperty("correctOptionIds") List<String> correctOptionIds,
                                @JsonProperty("explanation") String explanation,
                                @JsonProperty("points") int points) {
        this.id = id;
        this.prompt = prompt;
        this.options = options;
        this.correctOptionIds = correctOptionIds != null ? List.copyOf(correctOptionIds)
                : correctOptionId == null || correctOptionId.isBlank() ? List.of() : List.of(correctOptionId);
        this.correctOptionId = this.correctOptionIds.size() == 1 ? this.correctOptionIds.get(0) : null;
        this.explanation = explanation;
        this.points = points;
    }
}
