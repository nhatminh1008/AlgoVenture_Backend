package edu.algoventure.dto.response;

import java.util.List;

public record ChallengeSetFeedback(int completedLessons, int totalLessons, List<String> completedLessonIds, List<Lesson> lessons) {
    public record Lesson(String lessonId, String difficulty, int correctFirstResponses,
                         int incorrectFirstResponses, int timedOutStages) {}
}
