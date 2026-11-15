package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class LessonProgressResponse {
    String lessonId;
    int highestStage;
    String status;
    String firstCompletedAt;
    String lastCompletedAt;
}
