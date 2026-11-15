package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class AnalyticsCountsResponse {
    long users;
    long classrooms;
    long assignments;
    long quizzes;
    long materials;
    long enrollments;
    long algorithms;
}
