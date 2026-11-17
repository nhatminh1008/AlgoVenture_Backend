package edu.algoventure.dto.response;

import java.time.OffsetDateTime;

public record AchievementRuleResponse(String id, long version, String name, String description, String icon,
                                      String lessonId, Integer round, Integer minimumScore, Integer minimumStars,
                                      boolean enabled, OffsetDateTime updatedAt) {
}
