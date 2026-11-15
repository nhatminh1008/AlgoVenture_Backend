package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class LessonRuleResponse {
    String id;
    boolean published;
    java.util.List<String> prerequisites;
    String name;
    String difficulty;
    int timeLimit;
    java.util.List<Integer> starThresholds;
    boolean hintsAllowed;
}
