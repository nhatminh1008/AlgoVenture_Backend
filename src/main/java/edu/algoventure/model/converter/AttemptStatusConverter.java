package edu.algoventure.model.converter;

import edu.algoventure.enums.AttemptStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class AttemptStatusConverter implements AttributeConverter<AttemptStatus, String> {
    @Override
    public String convertToDatabaseColumn(AttemptStatus value) {
        return value == null ? null : value.value();
    }

    @Override
    public AttemptStatus convertToEntityAttribute(String value) {
        return value == null ? null : AttemptStatus.fromValue(value);
    }
}
