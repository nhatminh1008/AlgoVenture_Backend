package edu.algoventure.dto.response;

import edu.algoventure.enums.AlgorithmStatus;
import lombok.Value;

@Value
public class CurriculumLessonResponse {
    String id;
    String name;
    AlgorithmStatus status;
    String difficulty;
    Object config;
}
