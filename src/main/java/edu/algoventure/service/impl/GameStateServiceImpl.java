package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.dto.response.GameProfileResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.LessonProgressResponse;
import edu.algoventure.dto.response.PracticeHistoryEntryResponse;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LearnerActivityDay;
import edu.algoventure.repository.LearnerActivityDayRepository;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.LessonProgressRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.GameStageScores;
import edu.algoventure.service.GuestBubbleTransferService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.MapCourseService;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GameStateServiceImpl implements GameStateService {
  private final MapCourseService mapCourses;
  private final PortalService portal;
  private final AccountService users;
  private final AccountRepository accounts;
  private final LearnerActivityDayRepository activityDays;
  private final LessonProgressRepository lessonProgress;
  private final CompletionRecordRepository lessonCompletions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final BubbleNextActionService bubbleNextActions;
  private final GameChallengeRepository challenges;
  private final LearningAttemptRepository learningAttempts;
  private final GuestBubbleTransferService guestBubble;
  private final TopicEntryService topicEntries;
  private final GameStageScores stageScores;

  @Override
  public GameStateResponse state(String uid, String completedAttempt, String ratingLessonId) {
    var learner = accounts.findGameProfile(uid).orElseThrow(ResourceNotFoundException::new);
    var history = acceptedAttempts.findTop50ByUserIdAndAssignmentIdIsNullAndPracticeEventIdIsNotNullOrderByCompletedAtDescPracticeEventIdDesc(uid).stream()
        .map(event -> new PracticeHistoryEntryResponse(event.getLessonId(), event.getCompletedAt().toString())).toList();
    var dates = activityDays.findAllByUserIdOrderByActivityDate(uid).stream()
        .map(LearnerActivityDay::getActivityDate).map(LocalDate::toString).toList();
    var profile = new GameProfileResponse(learner.getDisplayName(), learner.getAvatar(), learner.getAvatarImage(),
        users.byId(uid).joined(), history, dates);
    var completion = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(uid)
        .forEach(row -> completion.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
    var guestTrial = guestBubble.find(uid).orElse(null);
    if (guestTrial != null && guestTrial.passedEasy()) completion.add("bubble", 1, null);
    var otherProgress = lessonProgress.findAllByUserIdOrderByLessonId(uid).stream()
        .filter(row -> !row.getLessonId().startsWith("linked-"))
        .map(row -> new LessonProgressResponse(row.getLessonId(), row.getHighestStage(), row.getStatus(),
            Objects.toString(row.getFirstCompletedAt(), null), Objects.toString(row.getLastCompletedAt(), null)));
    var linkedLevels = completion.linkedLevels();
    var linkedProgress = linkedLevels.keySet().stream().map(lessonId -> {
      var progress = completion.linkedProgress(lessonId);
      var completedAt = Objects.toString(progress.completedAt(), null);
      return new LessonProgressResponse(lessonId, progress.highestStage(), progress.status(), completedAt, completedAt);
    });
    var progressRows = Stream.concat(otherProgress, linkedProgress)
        .sorted(Comparator.comparing(LessonProgressResponse::getLessonId)).toList();
    var bubbleDifficulties = acceptedAttempts.findCompletedBubbleDifficulties(uid);
    if (guestTrial != null)
      bubbleDifficulties = Stream.concat(bubbleDifficulties.stream(), guestTrial.difficulties().stream()).distinct().toList();
    if (completion.isComplete("bubble") && bubbleDifficulties.stream().noneMatch(level -> level.equals("easy") || level.equals("hard")))
      bubbleDifficulties = java.util.stream.Stream.concat(bubbleDifficulties.stream(), Stream.of("hard")).toList();
    var mixedDifficulties = acceptedAttempts.findCompletedMapMixedDifficulties(uid).stream()
        .collect(Collectors.groupingBy(AcceptedAttemptRepository.MixedDifficulty::getLessonId,
            Collectors.mapping(AcceptedAttemptRepository.MixedDifficulty::getDifficulty, Collectors.toList())));
    var entries = topicEntries.entries(uid, completedAttempt);
    return new GameStateResponse(profile, completion.completed(), linkedLevels, progressRows, null, null,
        bubbleDifficulties, bubbleNextActions.latest(uid),
        completion.isComplete("selection") || challenges.existsByUserIdAndLessonIdAndAssignmentIdIsNull(uid, "selection")
            || learningAttempts.hasStartedSelectionOnMap(uid), guestTrial == null ? null : guestTrial.trialId(), null, null, null,
        mixedDifficulties, mapCourses.stages(uid), entries.passedLessons(), entries.passedDifficulties(),
        stageScores.mapBestStars(uid, ratingLessonId), entries.unlockedLessons(),
        entries.unlockedTopics(), entries.newLesson(), entries.newTopic());
  }
}
