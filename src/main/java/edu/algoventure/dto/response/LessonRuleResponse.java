package edu.algoventure.dto.response;

import lombok.Value;
import java.util.List;

@Value
public class LessonRuleResponse {
    String id;
    boolean published;
    List<String> prerequisites;
    String name;
    String difficulty;
    int timeLimit;
    List<Integer> starThresholds;
    boolean hintsAllowed;
    String sortOrder;
}
