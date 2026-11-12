package edu.algoventure.service.impl;

import edu.algoventure.domain.game.LessonCompletionSnapshot;
import edu.algoventure.dto.response.GameProfileResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.LessonProgressResponse;
import edu.algoventure.dto.response.PracticeHistoryEntryResponse;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LearnerActivityDay;
import edu.algoventure.repository.LearnerActivityDayRepository;
import edu.algoventure.repository.LearnerProfileRepository;
import edu.algoventure.repository.LessonCompletionRepository;
import edu.algoventure.repository.LessonProgressRepository;
import edu.algoventure.repository.PracticeEventRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.PortalService;
import java.time.LocalDate;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GameStateServiceImpl implements GameStateService {
  private final PortalService portal;
  private final AccountService users;
  private final LearnerProfileRepository profiles;
  private final LearnerActivityDayRepository activityDays;
  private final LessonProgressRepository lessonProgress;
  private final LessonCompletionRepository lessonCompletions;
  private final PracticeEventRepository practiceEvents;

  @Override
  public GameStateResponse state(String uid) {
    var learner = profiles.findById(uid).orElseThrow(ResourceNotFoundException::new);
    var history = practiceEvents.findTop50ByUserIdOrderByCompletedAtDescIdDesc(uid).stream()
        .map(event -> new PracticeHistoryEntryResponse(event.getLessonId(), event.getCompletedAt().toString())).toList();
    var dates = activityDays.findAllByUserIdOrderByActivityDate(uid).stream()
        .map(LearnerActivityDay::getActivityDate).map(LocalDate::toString).toList();
    var profile = new GameProfileResponse(learner.getDisplayName(), learner.getAvatar(), learner.getAvatarImage(),
        users.byId(uid).joined(), history, dates);
    var completion = new LessonCompletionSnapshot(portal.catalog()::isCurrent);
    lessonCompletions.findAllByUserIdOrderByLessonIdAscStageAsc(uid)
        .forEach(row -> completion.add(row.getLessonId(), row.getStage()));
    var progressRows = lessonProgress.findAllByUserIdOrderByLessonId(uid).stream().map(row ->
        new LessonProgressResponse(row.getLessonId(), row.getHighestStage(), row.getStatus(),
            Objects.toString(row.getFirstCompletedAt(), null), Objects.toString(row.getLastCompletedAt(), null))).toList();
    return new GameStateResponse(profile, completion.completed(), completion.linkedLevels(), progressRows, null, null);
  }
}
