package edu.algoventure.dto.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;

public record AchievementRuleRequest(@NotNull Boolean enabled) {
    @JsonAnySetter
    public void rejectUnknownField(String key, Object value) {
        throw new IllegalArgumentException("Chỉ được cập nhật trạng thái nhận thành tựu.");
    }
}
