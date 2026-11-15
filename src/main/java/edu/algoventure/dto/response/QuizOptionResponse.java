package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Value;

@Value
public class QuizOptionResponse {
    String id;
    String text;

    @JsonCreator
    public QuizOptionResponse(@JsonProperty("id") String id,
                              @JsonProperty("text") String text) {
        this.id = id;
        this.text = text;
    }
}
