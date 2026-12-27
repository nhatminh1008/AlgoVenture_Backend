package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.model.Algorithm;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Access to personal map difficulty levels, independent of classroom assignment settings. */
@Service
@RequiredArgsConstructor
public class MapDifficultyAccess {
    private final TopicEntryService entries;

    public void require(String userId, Algorithm lesson, GameDifficulty requested) {
        if (!allows(userId, lesson, requested, null)) {
            throw ApplicationException.validationFailed("Độ khó này chưa được mở. Vui lòng đồng bộ và chọn mức đã mở.");
        }
    }

    boolean allows(String userId, Algorithm lesson, GameDifficulty requested, TopicEntryService.Entries snapshot) {
        return !LessonConfiguration.DIFFICULTY_PRESETS.contains(lesson.getId())
                || requested != null && entries.canSelectDifficulty(userId, lesson.getId(), requested,
                    GameDifficulty.valueOf(lesson.getDifficulty().name()), snapshot);
    }
}
