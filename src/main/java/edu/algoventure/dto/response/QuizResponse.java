package edu.algoventure.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class QuizResponse {
    String id;
    String classId;
    String title;
    String description;
    String status;
    String due;
    List<QuizQuestionResponse> questions;
    String createdAt;
    String updatedAt;
    List<String> materialIds = List.of();
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String archivedAt;
}
