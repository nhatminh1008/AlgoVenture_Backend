package edu.algoventure.service.impl;

import edu.algoventure.model.AuditEvent;
import edu.algoventure.repository.AuditEventRepository;
import edu.algoventure.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Owns audit-event persistence; callers supply the actor and business action only. */
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {
  private final AuditEventRepository auditEvents;

  public void log(String actorId, String action) {
    auditEvents.save(new AuditEvent(java.util.UUID.randomUUID().toString(), actorId, action));
  }
}
