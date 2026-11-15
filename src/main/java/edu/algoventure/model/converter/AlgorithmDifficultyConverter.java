package edu.algoventure.model.converter;

import edu.algoventure.enums.AlgorithmDifficulty;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class AlgorithmDifficultyConverter implements AttributeConverter<AlgorithmDifficulty, String> {
    @Override
    public String convertToDatabaseColumn(AlgorithmDifficulty value) {
        return value == null ? null : value.value();
    }

    @Override
    public AlgorithmDifficulty convertToEntityAttribute(String value) {
        return value == null ? null : AlgorithmDifficulty.fromValue(value);
    }
}
