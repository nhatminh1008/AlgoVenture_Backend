package edu.algoventure.service;

import edu.algoventure.dto.request.GuestBubbleTrialRequest;
import edu.algoventure.model.CompletionRecord;
import edu.algoventure.repository.CompletionRecordRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GuestBubbleTransferService {
    private final JdbcTemplate jdbc;
    private final CompletionRecordRepository completions;
//  Hàm lưu tiến độ guess
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID registerTrial(String userId, GuestBubbleTrialRequest trial) {
        if (trial == null || new UUID(0, 0).equals(trial.id())) return null;
        int inserted = jdbc.update("""
                INSERT INTO guest_bubble_transfers(trial_id, user_id, completed_levels)
                VALUES (?, ?, ?) ON CONFLICT (trial_id) DO NOTHING
                """, trial.id(), userId, trial.completedLevels());
        if (inserted == 0) return null;
        // Only carry over map progress. Imported trial results do not produce an official attempt or score.
        if ((trial.completedLevels() & 5) != 0)
            completions.save(new CompletionRecord(UUID.randomUUID().toString(), userId, "bubble", 1, Instant.now()));
        return trial.id();
    }

    public Optional<Transfer> find(String userId) {
        return jdbc.query("""
                SELECT trial_id, completed_levels FROM guest_bubble_transfers WHERE user_id = ?
                """, (row, index) -> new Transfer(row.getObject(1, UUID.class), row.getInt(2)), userId)
                .stream().findFirst();
    }

    public record Transfer(UUID trialId, int completedLevels) {
        public boolean passedEasy() { return (completedLevels & 1) != 0; }

        public List<String> difficulties() {
            var names = List.of("easy", "medium", "hard");
            return IntStream.range(0, names.size()).filter(level -> (completedLevels & (1 << level)) != 0)
                    .mapToObj(names::get).toList();
        }
    }
}
