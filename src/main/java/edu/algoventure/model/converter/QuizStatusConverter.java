package edu.algoventure.model.converter;

import edu.algoventure.enums.QuizStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class QuizStatusConverter implements AttributeConverter<QuizStatus, String> {
    @Override
    public String convertToDatabaseColumn(QuizStatus value) {
        return value == null ? null : value.value();
    }

    @Override
    public QuizStatus convertToEntityAttribute(String value) {
        return value == null ? null : QuizStatus.fromValue(value);
    }
}
