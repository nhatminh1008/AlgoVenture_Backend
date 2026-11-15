package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value
public class LeaderboardEntryResponse {
    String id;
    String name;
    String avatar;
    String avatarImage;
    String color;
    int climb;
    @JsonProperty("isPlayer")
    boolean player;
    long score;
    int rank;
}
