package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class FeatureResponse {
    String id;
    String category;
    String title;
    String description;
    boolean enabled;
}
