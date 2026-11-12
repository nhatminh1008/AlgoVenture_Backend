package edu.algoventure.service;

public interface AuditService {
  void log(String actorId, String action);
}
