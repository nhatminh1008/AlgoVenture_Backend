package edu.algoventure.security;

import java.io.Serializable;

/**
 * Identifies the account and authentication version captured at portal login.
 */
public record PortalSession(String accountId, long authVersion) implements Serializable {
}
