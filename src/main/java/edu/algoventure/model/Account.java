package edu.algoventure.model;



/** Public account data. Password hashes are never serialized. */
public record Account(
      String id, String email, String name, String role, String status, String joined) {}
