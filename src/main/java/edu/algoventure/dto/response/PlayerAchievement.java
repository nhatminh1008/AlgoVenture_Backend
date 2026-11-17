package edu.algoventure.dto.response;

import java.time.OffsetDateTime;

public record PlayerAchievement(String id, String name, String description, String icon, OffsetDateTime awardedAt) {
}
