package edu.algoventure.model.converter;

import edu.algoventure.enums.AssignmentStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class AssignmentStatusConverter implements AttributeConverter<AssignmentStatus, String> {
    @Override
    public String convertToDatabaseColumn(AssignmentStatus value) {
        return value == null ? null : value.value();
    }

    @Override
    public AssignmentStatus convertToEntityAttribute(String value) {
        return value == null ? null : AssignmentStatus.fromValue(value);
    }
}
