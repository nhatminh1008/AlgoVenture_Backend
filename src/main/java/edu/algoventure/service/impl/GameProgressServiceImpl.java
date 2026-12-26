package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonCompletionSnapshot.LinkedProgress;
import edu.algoventure.model.LearnerActivityDay;
import edu.algoventure.model.LearnerActivityDayId;
import edu.algoventure.model.LessonProgress;
import edu.algoventure.model.LessonProgressId;
import edu.algoventure.repository.LearnerActivityDayRepository;
import edu.algoventure.repository.LessonProgressRepository;
import edu.algoventure.service.GameProgressService;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class GameProgressServiceImpl implements GameProgressService {
  private static final ZoneId ACTIVITY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

  private final LessonProgressRepository lessons;
  private final LearnerActivityDayRepository activityDays;
  private final EntityManager entityManager;

  @Override
  public void recordAcceptedAttempt(String userId, String lessonId, int stage, boolean completed, Instant now) {
    var previous = lessons.findById(new LessonProgressId(userId, lessonId)).orElse(null);
    int highestStage = previous == null ? stage : Math.max(previous.getHighestStage(), stage);
    boolean lessonCompleted = completed || (previous != null && "completed".equals(previous.getStatus()));
    var firstCompleted = previous == null ? null : previous.getFirstCompletedAt();
    var lastCompleted = previous == null ? null : previous.getLastCompletedAt();
    if (completed) {
      if (firstCompleted == null) firstCompleted = now;
      lastCompleted = now;
    }
    var row = new LessonProgress(userId, lessonId, highestStage,
        lessonCompleted ? "completed" : "in_progress", firstCompleted, lastCompleted);
    // Completion holds the account write lock, so a missing key is a new row.
    if (previous == null) entityManager.persist(row);
    else lessons.save(row);
    recordActivityDay(userId, now);
  }

  @Override
  public void recordAcceptedLinkedAttempt(String userId, String lessonId, LinkedProgress progress, Instant activityAt) {
    var completedAt = progress.completedAt();
    lessons.save(new LessonProgress(userId, lessonId, progress.highestStage(), progress.status(), completedAt, completedAt));
    recordActivityDay(userId, activityAt);
  }

  private void recordActivityDay(String userId, Instant now) {
    var date = LocalDate.ofInstant(now, ACTIVITY_ZONE);
    var previous = activityDays.findById(new LearnerActivityDayId(userId, date)).orElse(null);
    if (previous == null) entityManager.persist(new LearnerActivityDay(userId, date, now, now));
    else activityDays.save(new LearnerActivityDay(userId, date, previous.getFirstActivityAt(), now));
  }
}
