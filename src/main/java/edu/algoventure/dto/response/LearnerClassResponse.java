package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class LearnerClassResponse {
    String id;
    String title;
    String instructorName;
    String joinedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String archivedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String lockedAt;
}
