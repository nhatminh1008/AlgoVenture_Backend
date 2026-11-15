package edu.algoventure.model.converter;

import edu.algoventure.enums.UserRole;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class UserRoleConverter implements AttributeConverter<UserRole, Short> {
    @Override
    public Short convertToDatabaseColumn(UserRole value) {
        return value == null ? null : (short) value.code();
    }

    @Override
    public UserRole convertToEntityAttribute(Short value) {
        return value == null ? null : UserRole.fromCode(value);
    }
}
