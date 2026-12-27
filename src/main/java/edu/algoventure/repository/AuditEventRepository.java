package edu.algoventure.repository;

import edu.algoventure.enums.AuditOutcome;
import edu.algoventure.enums.UserRole;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.AuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventRepository extends JpaRepository<AuditEvent, String> {
    @Query("select distinct event.action from AuditEvent event order by event.action")
    List<String> recordedActions();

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
            where (cast(:from as OffsetDateTime) is null or event.createdAt >= :from)
              and (cast(:until as OffsetDateTime) is null or event.createdAt < :until)
              and (:kind = '' or event.action = :kind)
              and (:term = '' or event.action in :matchingKinds
                or locate(:term, function('translate' as String, lower(concat(
                    coalesce(account.name, ''), ' ', coalesce(account.email, ''), ' ',
                    coalesce(target.name, ''), ' ', coalesce(target.email, ''), ' ', event.action, ' ', coalesce(event.changedFields, ''))),
                    :accents, :ascii)) > 0)
            order by event.createdAt desc, event.id desc
            """)
    Slice<LogEntry> findEntries(OffsetDateTime from, OffsetDateTime until, String kind, String term,
                                List<String> matchingKinds, String accents, String ascii, Pageable page);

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
