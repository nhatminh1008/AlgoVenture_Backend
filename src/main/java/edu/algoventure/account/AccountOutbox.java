package edu.algoventure.account;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class AccountOutbox {
    public enum Change { AccountDeactivated, AccountReactivated }

    public record Committed(String accountId, long version, Change change) {}

    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher publisher;

    // AccountService flushes the status and authVersion before this insert.
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String id, Change change) {
        Long version = jdbc.queryForObject("""
                INSERT INTO account_outbox(event_id,account_id,auth_version,event_type,recipient)
                SELECT ?,id,auth_version,?,email FROM app_users WHERE id=? RETURNING auth_version
                """, Long.class, UUID.randomUUID(), change.name(), id);
        publisher.publishEvent(new Committed(id, version, change));
    }
}
