package edu.algoventure.repository;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventRepository extends JpaRepository<AuditEvent, String> {
  @Query("""
      select event.action as action, event.createdAt as createdAt, account.name as actor
      from AuditEvent event left join Account account on account.id = event.actorId
      order by event.createdAt desc
      """)
  List<LogEntry> findRecent(Pageable page);

  interface LogEntry {
    String getAction();
    OffsetDateTime getCreatedAt();
    String getActor();
  }
}
