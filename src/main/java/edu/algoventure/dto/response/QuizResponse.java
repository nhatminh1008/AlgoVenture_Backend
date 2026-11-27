package edu.algoventure.dto.response;

import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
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
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    LocalTime dueTime;
    Integer maxAttempts;
    Boolean allowRetake;
    Integer recipientCount;
    List<QuizQuestionResponse> questions;
    String createdAt;
    String updatedAt;
    List<String> materialIds = List.of();
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String archivedAt;
}
