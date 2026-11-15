package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Value;

@Value
public class QuizSubmissionAnswerResponse {
    String questionId;
    Integer selectedIndex;

    @JsonCreator
    public QuizSubmissionAnswerResponse(@JsonProperty("questionId") String questionId,
                                        @JsonProperty("selectedIndex") Integer selectedIndex) {
        this.questionId = questionId;
        this.selectedIndex = selectedIndex;
    }
}
