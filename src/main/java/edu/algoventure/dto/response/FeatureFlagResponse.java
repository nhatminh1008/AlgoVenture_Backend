package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class FeatureFlagResponse {
    String id;
    boolean enabled;
}
