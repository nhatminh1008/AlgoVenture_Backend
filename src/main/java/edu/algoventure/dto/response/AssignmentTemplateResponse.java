package edu.algoventure.dto.response;

import java.util.List;
import java.util.Map;

public record AssignmentTemplateResponse(String id, String title, String description, boolean locked,
    List<String> algorithmIds, Map<String, Map<String, Object>> algorithmConfigs) {
}
