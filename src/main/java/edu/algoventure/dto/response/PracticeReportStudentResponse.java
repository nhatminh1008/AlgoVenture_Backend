package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class PracticeReportStudentResponse {
    String userId;
    String name;
    int minigameAttempts;
    int supplementaryAttempts;
    int observations;
    int correctFirstResponses;
}
