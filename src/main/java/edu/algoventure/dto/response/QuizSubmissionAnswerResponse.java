package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Value;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

@Value
public class QuizSubmissionAnswerResponse {
    String questionId;
    Integer selectedIndex;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> selectedOptionIds;

    @JsonCreator
    public QuizSubmissionAnswerResponse(@JsonProperty("questionId") String questionId,
                                        @JsonProperty("selectedIndex") Integer selectedIndex,
                                        @JsonProperty("selectedOptionIds") List<String> selectedOptionIds) {
        this.questionId = questionId;
        this.selectedIndex = selectedIndex;
        this.selectedOptionIds = selectedOptionIds;
    }
}
