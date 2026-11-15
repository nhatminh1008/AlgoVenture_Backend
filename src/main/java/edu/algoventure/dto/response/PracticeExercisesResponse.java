package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class PracticeExercisesResponse {
    List<PracticeExerciseResponse> exercises;
}
