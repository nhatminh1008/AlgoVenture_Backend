package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class LeaderboardResponse {
    List<LeaderboardEntryResponse> entries;
    LeaderboardEntryResponse player;
    String period;
}
