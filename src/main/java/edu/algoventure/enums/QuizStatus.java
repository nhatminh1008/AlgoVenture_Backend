package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum QuizStatus implements WireValue {
    DRAFT("Draft"), // Instructor lưu và chỉnh sửa quiz trước khi giao cho học viên. Giảng viên có thể lưu dù câu hỏi hoặc đáp án còn thiếu
    PUBLISHED("Published"),
    CLOSED("Closed");

    private final String value;

    QuizStatus(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static QuizStatus fromValue(String value) {
        return WireValue.parse(QuizStatus.class, value);
    }
}
