package edu.algoventure.service;

import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Classroom;
import edu.algoventure.repository.ClassroomRepository;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ClassroomJoinCodeService {
    private static final Duration VALIDITY = Duration.ofMinutes(10);
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ClassroomRepository classrooms;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public Status status(String owner, String classId) {
        var classroom = classrooms.findByIdAndInstructorId(classId, owner)
                .orElseThrow(ResourceNotFoundException::new);
        requireActive(classroom);
        return latestStatus(classId, OffsetDateTime.now(ZoneOffset.UTC));
    }

    @Transactional
    public Status issue(String owner, String classId) {
        var classroom = classrooms.lockForUpdate(classId)
                .filter(value -> value.getInstructorId().equals(owner)).orElseThrow(ResourceNotFoundException::new);
        requireActive(classroom);
        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var current = latestStatus(classId, now);
        if (current.code() != null) return current;

        for (int attempt = 0; attempt < 8; attempt++) {
            var code = new StringBuilder(8);
            for (int i = 0; i < 8; i++) code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            String value = code.toString();
            var expiresAt = now.plus(VALIDITY);
            int inserted = jdbc.update("""
                    INSERT INTO classroom_join_codes (code, classroom_id, issued_at, expires_at)
                    VALUES (?, ?, ?, ?) ON CONFLICT (code) DO NOTHING
                    """, value, classId, now, expiresAt);
            if (inserted == 1) return new Status(value, expiresAt, now, false);
        }
        throw ApplicationException.serviceUnavailable("Chưa cấp được mã tham gia. Vui lòng thử lại.");
    }

    @Transactional
    public Classroom requireUsableClass(String input) {
        String code = input.toUpperCase(Locale.ROOT);
        String classId = jdbc.query("SELECT classroom_id FROM classroom_join_codes WHERE code = ?",
                (row, index) -> row.getString("classroom_id"), code).stream().findFirst()
                .orElseThrow(() -> ApplicationException.validationFailed("Mã mời không tồn tại."));
        var classroom = classrooms.lockForUse(classId).orElseThrow(ResourceNotFoundException::new);
        requireActive(classroom);
        // Re-read the cutoff after locking the classroom, so archive/reopen cannot revive a code.
        var expiresAt = jdbc.queryForObject("SELECT expires_at FROM classroom_join_codes WHERE code = ?",
                (row, index) -> row.getObject("expires_at", OffsetDateTime.class), code);
        if (!OffsetDateTime.now(ZoneOffset.UTC).isBefore(expiresAt))
            throw ApplicationException.validationFailed("Mã tham gia đã hết hạn. Hãy xin mã mới từ giảng viên.");
        return classroom;
    }

    public void expire(String classId, OffsetDateTime now) {
        jdbc.update("UPDATE classroom_join_codes SET expires_at = ? WHERE classroom_id = ? AND expires_at > ?",
                now, classId, now);
    }

    private Status latestStatus(String classId, OffsetDateTime now) {
        return jdbc.query("""
                SELECT code, expires_at FROM classroom_join_codes
                WHERE classroom_id = ? AND issued_at IS NOT NULL
                ORDER BY issued_at DESC LIMIT 1
                """, (row, index) -> {
            var expiresAt = row.getObject("expires_at", OffsetDateTime.class);
            return now.isBefore(expiresAt)
                    ? new Status(row.getString("code"), expiresAt, now, false)
                    : new Status(null, null, now, true);
        }, classId).stream().findFirst().orElseGet(() -> new Status(null, null, now, false));
    }

    private static void requireActive(Classroom classroom) {
        if (classroom.getLockedAt() != null) throw ApplicationException.classroomLocked();
        if (classroom.getArchivedAt() != null)
            throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    }

    public record Status(String code, OffsetDateTime expiresAt, OffsetDateTime serverTime, boolean expired) {}
}
