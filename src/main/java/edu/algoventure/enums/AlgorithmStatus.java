package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum AlgorithmStatus implements WireValue {
  DRAFT("Draft"),
  PUBLISHED("Published"),
  RETIRED("Retired");

  private final String value;

  AlgorithmStatus(String value) {
    this.value = value;
  }

  @Override
  @JsonValue
  public String value() {
    return value;
  }

  @JsonCreator
  public static AlgorithmStatus fromValue(String value) {
    return WireValue.parse(AlgorithmStatus.class, value);
  }
}
