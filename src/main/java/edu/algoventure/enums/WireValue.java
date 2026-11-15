package edu.algoventure.enums;

interface WireValue {
    String value();

    static <E extends Enum<E> & WireValue> E parse(Class<E> type, String value) {
        for (E constant : type.getEnumConstants()) {
            if (constant.value().equals(value)) return constant;
        }
        throw new IllegalArgumentException("Giá trị không hợp lệ cho " + type.getSimpleName());
    }
}
