package edu.algoventure.service;

import edu.algoventure.exception.ApplicationException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

@Service
public class AdminInteractionLog implements ApplicationRunner {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int PAGE_SIZE = 50;
    private static final int BACKFILL_BATCH_SIZE = 500;
    private static final String INSERT_CODE = """
            INSERT INTO gameplay_log_player_codes (user_id, player_code) VALUES (?, ?)
            ON CONFLICT (user_id) DO NOTHING
            """;
    private static final String SELECT_EVENTS = """
            SELECT player_code, event_day, lesson_id, event_kind, sequence_no, correct
            FROM admin_interaction_log
            """;
    private static final String PAGE_EVENTS = """
            ORDER BY event_day DESC, player_code, lesson_id, sequence_no, event_kind, correct
            LIMIT ? OFFSET ?
            """;
    private static final RowMapper<Event> EVENT = (row, index) -> new Event(
            row.getString("player_code"), row.getObject("event_day", LocalDate.class),
            row.getString("lesson_id"), row.getString("event_kind"),
            row.getInt("sequence_no"), row.getObject("correct", Boolean.class));

    private final JdbcTemplate jdbc;
    private final SecretKeySpec key;

    public AdminInteractionLog(JdbcTemplate jdbc,
                               @Value("${app.admin-interaction-log.secret:}") String configuredKey) {
        this.jdbc = jdbc;
        if (configuredKey.isBlank()) {
            this.key = null;
            return;
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(configuredKey.strip());
        } catch (IllegalArgumentException invalidEncoding) {
            throw invalidKey();
        }
        if (decoded.length < 32) {
            throw invalidKey();
        }
        this.key = new SecretKeySpec(decoded, ALGORITHM);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (key == null) {
            return;
        }
        List<String> userIds;
        do {
            userIds = jdbc.queryForList("""
                    SELECT account.id
                    FROM app_users account
                    WHERE EXISTS (SELECT 1 FROM learning_attempts attempt WHERE attempt.user_id = account.id)
                      AND NOT EXISTS (SELECT 1 FROM gameplay_log_player_codes code WHERE code.user_id = account.id)
                    ORDER BY account.id
                    LIMIT ?
                    """, String.class, BACKFILL_BATCH_SIZE);
            if (!userIds.isEmpty()) {
                // The persisted mapping also acts as a checkpoint if startup is interrupted.
                jdbc.batchUpdate(INSERT_CODE, userIds, BACKFILL_BATCH_SIZE, (statement, userId) -> {
                    statement.setString(1, userId);
                    statement.setString(2, playerCode(userId));
                });
            }
        } while (userIds.size() == BACKFILL_BATCH_SIZE);
    }

    public void registerPlayer(String userId) {
        if (key != null) {
            jdbc.update(INSERT_CODE, userId, playerCode(userId));
        }
    }

    public Page page(int page, String playerCode) {
        if (key == null) {
            throw ApplicationException.serviceUnavailable("Nhật ký tương tác chưa được cấu hình.");
        }
        long offset = (long) page * PAGE_SIZE;
        var rows = playerCode == null
                ? jdbc.query(SELECT_EVENTS + PAGE_EVENTS, EVENT, PAGE_SIZE + 1, offset)
                : jdbc.query(SELECT_EVENTS + "WHERE player_code = ?\n" + PAGE_EVENTS,
                        EVENT, playerCode, PAGE_SIZE + 1, offset);
        boolean hasNext = rows.size() > PAGE_SIZE;
        return new Page(hasNext ? rows.subList(0, PAGE_SIZE) : rows, hasNext);
    }

    private String playerCode(String userId) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(
                    ("algoventure:admin-interaction-log:v1:" + userId).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC-SHA-256 is unavailable.", failure);
        }
    }

    private static IllegalArgumentException invalidKey() {
        return new IllegalArgumentException("GAMEPLAY_LOG_HMAC_KEY must encode at least 32 random bytes in Base64.");
    }

    public record Event(String playerCode, LocalDate eventDay, String lessonId,
                        String eventKind, int sequenceNo, Boolean correct) {}

    public record Page(List<Event> events, boolean hasNext) {}
}
