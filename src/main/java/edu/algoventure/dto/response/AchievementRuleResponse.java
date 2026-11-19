package edu.algoventure.dto.response;

public record AchievementRuleResponse(String id, String name, String description, String icon, String group,
                                      String englishName, String englishDescription, boolean enabled) {
}
