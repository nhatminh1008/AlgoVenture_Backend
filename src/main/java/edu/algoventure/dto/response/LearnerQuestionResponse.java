package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import lombok.Value;

@Value
public class LearnerQuestionResponse {
    String id;
    String prompt;
    List<String> options;
    int points;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    Integer correctIndex;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String explanation;
}
