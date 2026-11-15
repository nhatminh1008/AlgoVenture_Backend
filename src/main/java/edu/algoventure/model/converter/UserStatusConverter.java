package edu.algoventure.model.converter;

import edu.algoventure.enums.UserStatus;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class UserStatusConverter implements AttributeConverter<UserStatus, Short> {
    @Override
    public Short convertToDatabaseColumn(UserStatus value) {
        return value == null ? null : (short) value.code();
    }

    @Override
    public UserStatus convertToEntityAttribute(Short value) {
        return value == null ? null : UserStatus.fromCode(value);
    }
}
