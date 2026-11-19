package edu.algoventure.dto.response;

import lombok.Value;
import java.util.List;
import java.util.Map;

@Value
public class LessonRuleResponse {
    String id;
    boolean published;
    List<String> prerequisites;
    String name;
    String difficulty;
    int timeLimit;
    Map<String, Integer> timeLimitsByDifficulty;
    List<Integer> starThresholds;
    boolean hintsAllowed;
    String sortOrder;
}
