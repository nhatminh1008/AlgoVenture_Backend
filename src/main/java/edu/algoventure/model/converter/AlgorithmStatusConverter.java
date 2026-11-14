package edu.algoventure.model.converter;

import edu.algoventure.enums.AlgorithmStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class AlgorithmStatusConverter implements AttributeConverter<AlgorithmStatus, String> {
    @Override
    public String convertToDatabaseColumn(AlgorithmStatus value) {
        return value == null ? null : value.storedValue();
    }

    @Override
    public AlgorithmStatus convertToEntityAttribute(String value) {
        return value == null ? null : AlgorithmStatus.fromValue(value);
    }
}
