package edu.algoventure.dto.response;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

import lombok.Value;

@Value
public class CurriculumResponse {
    JsonNode topics;
    List<CurriculumLessonResponse> lessons;
    List<FeatureFlagResponse> features;
}
