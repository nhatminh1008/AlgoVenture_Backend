package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

@Value
public class ClassroomResponse {
    String id;
    String instructorId;
    String name;
    String description;
    String level;
    String createdAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String archivedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String lockedAt;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String exportedAt;
}
