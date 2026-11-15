package edu.algoventure.model.converter;

import edu.algoventure.enums.ClassroomLevel;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class ClassroomLevelConverter implements AttributeConverter<ClassroomLevel, String> {
    @Override
    public String convertToDatabaseColumn(ClassroomLevel value) {
        return value == null ? null : value.value();
    }

    @Override
    public ClassroomLevel convertToEntityAttribute(String value) {
        return value == null ? null : ClassroomLevel.fromValue(value);
    }
}
