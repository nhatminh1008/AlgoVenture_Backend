package edu.algoventure.repository;

import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventRepository extends JpaRepository<AuditEvent, String> {
    @Query("""
            select event.id as id, event.action as action, event.createdAt as createdAt,
              event.actorId as actorId, account.name as actor, account.email as actorEmail,
              event.targetAccountId as targetAccountId, target.name as targetAccountName,
              target.email as targetAccountEmail, event.changedFields as changedFields,
              event.previousRole as previousRole, event.requestedRole as requestedRole,
              event.source as source, event.outcome as outcome
            from AuditEvent event
            left join Account account on account.id = event.actorId
            left join Account target on target.id = event.targetAccountId
            order by event.createdAt desc, event.id desc
            """)
    List<LogEntry> findRecent(Pageable page);

    interface LogEntry {
        String getAction();

        OffsetDateTime getCreatedAt();

        String getActor();

        String getId();

        String getActorId();

        String getActorEmail();

        String getTargetAccountId();

        String getTargetAccountName();

        String getTargetAccountEmail();

        String getChangedFields();
        UserRole getPreviousRole();
        UserRole getRequestedRole();
        String getSource();
        AuditOutcome getOutcome();
    }
}
