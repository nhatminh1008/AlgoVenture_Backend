package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class GameProfileResponse {
    String name;
    String avatar;
    String avatarImage;
    String joinedAt;
    List<PracticeHistoryEntryResponse> history;
    List<String> practiceDays;
}
