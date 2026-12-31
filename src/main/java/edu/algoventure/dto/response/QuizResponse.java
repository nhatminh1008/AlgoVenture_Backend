package edu.algoventure.dto.response;

import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;
import lombok.AllArgsConstructor;

@Value
@AllArgsConstructor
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
    Integer durationMinutes;
    boolean answersPublished;
    boolean answersEverPublished;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String parentId;

    public QuizResponse(String id, String classId, String title, String description, String status, String due,
                        LocalTime dueTime, Integer maxAttempts, Boolean allowRetake, Integer recipientCount,
                        List<QuizQuestionResponse> questions, String createdAt, String updatedAt, String archivedAt) {
        this(id, classId, title, description, status, due, dueTime, maxAttempts, allowRetake, recipientCount,
                questions, createdAt, updatedAt, archivedAt, null, false, false, null);
    }

    public QuizResponse(String id, String classId, String title, String description, String status, String due,
                        LocalTime dueTime, Integer maxAttempts, Boolean allowRetake, Integer recipientCount,
                        List<QuizQuestionResponse> questions, String createdAt, String updatedAt, String archivedAt,
                        Integer durationMinutes, boolean answersPublished) {
        this(id, classId, title, description, status, due, dueTime, maxAttempts, allowRetake, recipientCount,
                questions, createdAt, updatedAt, archivedAt, durationMinutes, answersPublished, answersPublished, null);
    }
}
