package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.dto.response.GameProfileResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.LessonProgressResponse;
import edu.algoventure.dto.response.PracticeHistoryEntryResponse;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LessonProgress;
import edu.algoventure.repository.GameStateReadRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.repository.LessonProgressRepository;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.GameStageScores;
import edu.algoventure.service.GuestBubbleTransferService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.MapCourseService;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GameStateServiceImpl implements GameStateService {
  private final MapCourseService mapCourses;
  private final PortalService portal;
  private final GameStateReadRepository snapshots;
  private final LessonProgressRepository lessonProgress;
  private final CompletionRecordRepository lessonCompletions;
  private final AcceptedAttemptRepository acceptedAttempts;
  private final BubbleNextActionService bubbleNextActions;
  private final TopicEntryService topicEntries;
  private final GameStageScores stageScores;

  // Resolve the read-only plans for the first wave of submissions at startup. This ID
  // cannot refer to a live session and no gameplay, progress or receipt is created.
  @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
  @Transactional(readOnly = true)
  public void prepareResultQueries() {
    String unused = java.util.UUID.randomUUID().toString();
    snapshots.recentPractice(unused, Limit.of(50));
    snapshots.activityDates(unused);
    lessonProgress.findAllByUserIdOrderByLessonId(unused);
    lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(unused);
    topicEntries.entries(unused, null);
    stageScores.mapBestStars(unused, null);
  }

  @Override
  public GameStateResponse state(String uid, String completedAttempt, String ratingLessonId) {
    var learner = snapshots.overview(uid).orElseThrow(ResourceNotFoundException::new);
    boolean practice = learner.isPracticeRecorded();
    boolean logs = learner.isLogRecorded();
    boolean scores = learner.isScoreRecorded();
    boolean awards = learner.isAwardRecorded();
    List<PracticeHistoryEntryResponse> history = practice ? snapshots.recentPractice(uid, Limit.of(50)).stream()
        .map(event -> new PracticeHistoryEntryResponse(event.lessonId(), event.completedAt().toString())).toList() : List.of();
    List<String> dates = learner.isActivityRecorded() ? snapshots.activityDates(uid).stream()
        .map(LocalDate::toString).toList() : List.of();
    var profile = new GameProfileResponse(learner.getDisplayName(), learner.getAvatar(), learner.getAvatarImage(),
        learner.getJoined().toString(), history, dates);
    var completion = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    if (awards) lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(uid)
        .forEach(row -> completion.add(row.getLessonId(), row.getStage(), row.getCompletedAt()));
    var guestTrial = learner.getTrialId() == null ? null
        : new GuestBubbleTransferService.Transfer(learner.getTrialId(), learner.getGuestLevels());
    if (guestTrial != null && guestTrial.passedEasy()) completion.add("bubble", 1, null);
    List<LessonProgress> progress = learner.isProgressRecorded() ? lessonProgress.findAllByUserIdOrderByLessonId(uid) : List.of();
    var otherProgress = progress.stream()
        .filter(row -> !row.getLessonId().startsWith("linked-"))
        .map(row -> new LessonProgressResponse(row.getLessonId(), row.getHighestStage(), row.getStatus(),
            Objects.toString(row.getFirstCompletedAt(), null), Objects.toString(row.getLastCompletedAt(), null)));
    var linkedLevels = completion.linkedLevels();
    var linkedProgress = linkedLevels.keySet().stream().map(lessonId -> {
      var linked = completion.linkedProgress(lessonId);
      var completedAt = Objects.toString(linked.completedAt(), null);
      return new LessonProgressResponse(lessonId, linked.highestStage(), linked.status(), completedAt, completedAt);
    });
    var progressRows = Stream.concat(otherProgress, linkedProgress)
        .sorted(Comparator.comparing(LessonProgressResponse::getLessonId)).toList();
    List<String> bubbleDifficulties = learner.isBubbleReceipt() ? acceptedAttempts.findCompletedBubbleDifficulties(uid) : List.of();
    if (guestTrial != null)
      bubbleDifficulties = Stream.concat(bubbleDifficulties.stream(), guestTrial.difficulties().stream()).distinct().toList();
    if (completion.isComplete("bubble") && bubbleDifficulties.stream().noneMatch(level -> level.equals("easy") || level.equals("hard")))
      bubbleDifficulties = java.util.stream.Stream.concat(bubbleDifficulties.stream(), Stream.of("hard")).toList();
    Map<String, List<String>> mixedDifficulties = learner.isMixedReceipt() ? acceptedAttempts.findCompletedMapMixedDifficulties(uid).stream()
        .collect(Collectors.groupingBy(AcceptedAttemptRepository.MixedDifficulty::getLessonId,
            Collectors.mapping(AcceptedAttemptRepository.MixedDifficulty::getDifficulty, Collectors.toList()))) : Map.of();
    var entries = topicEntries.entries(uid, completedAttempt, guestTrial, practice || logs || scores, awards);
    // The overview also probes legacy non-terminal stage scores used by MapCourseService.
    var stages = learner.isCourseRecorded() ? mapCourses.stages(uid) : mapCourses.initialStages();
    boolean selectionStarted = completion.isComplete("selection") || learner.isSelectionStarted();
    return new GameStateResponse(profile, completion.completed(), linkedLevels, progressRows, null, null,
        bubbleDifficulties, logs ? bubbleNextActions.latest(uid) : null, selectionStarted,
        guestTrial == null ? null : guestTrial.trialId(), null, null, null,
        mixedDifficulties, stages, entries.passedLessons(), entries.passedDifficulties(),
        scores || practice ? stageScores.mapBestStars(uid, ratingLessonId) : Map.of(), entries.unlockedLessons(),
        entries.unlockedTopics(), entries.newLesson(), entries.newTopic());
  }
}
