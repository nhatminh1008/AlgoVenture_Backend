package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class ObservationSupportResponse {
    boolean automaticKeeps;
    boolean immediateFeedback;
    boolean fixedTailVisible;
    boolean hintsAvailable;
}
