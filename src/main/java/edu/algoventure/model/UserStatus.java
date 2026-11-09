package edu.algoventure.model;

/** Values persisted in {@code app_users.status}; only ACTIVE may authenticate. */
public enum UserStatus {
  ACTIVE("Active"),
  PENDING("Pending"),
  SUSPENDED("Suspended"),
  DEACTIVE("Deactive");

  private final String value;

  UserStatus(String value) { this.value = value; }

  public String value() { return value; }

  public boolean allowsAuthentication() { return this == ACTIVE; }
}
