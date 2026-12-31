package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import lombok.Value;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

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
    List<String> optionIds;
    boolean multipleChoice;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<String> correctOptionIds;

    @JsonCreator
    public LearnerQuestionResponse(@JsonProperty("id") String id, @JsonProperty("prompt") String prompt,
            @JsonProperty("options") List<String> options, @JsonProperty("points") int points,
            @JsonProperty("correctIndex") Integer correctIndex, @JsonProperty("explanation") String explanation,
            @JsonProperty("optionIds") List<String> optionIds, @JsonProperty("multipleChoice") boolean multipleChoice,
            @JsonProperty("correctOptionIds") List<String> correctOptionIds) {
        this.id = id;
        this.prompt = prompt;
        this.options = options;
        this.points = points;
        this.correctIndex = correctIndex;
        this.explanation = explanation;
        this.optionIds = optionIds;
        this.multipleChoice = multipleChoice;
        this.correctOptionIds = correctOptionIds;
    }

    public LearnerQuestionResponse(String id, String prompt, List<String> options, int points,
                                   Integer correctIndex, String explanation) {
        this(id, prompt, options, points, correctIndex, explanation, List.of(), false, null);
    }

    public static LearnerQuestionResponse present(QuizQuestionResponse question, List<QuizOptionResponse> options,
                                                   boolean reveal) {
        var ids = options.stream().map(QuizOptionResponse::getId).toList();
        var correct = question.getCorrectOptionIds();
        return new LearnerQuestionResponse(question.getId(), question.getPrompt(),
                options.stream().map(QuizOptionResponse::getText).toList(), question.getPoints(),
                reveal && correct.size() == 1 ? ids.indexOf(correct.getFirst()) : null,
                reveal ? question.getExplanation() : null, ids, correct.size() > 1, reveal ? correct : null);
    }
}
